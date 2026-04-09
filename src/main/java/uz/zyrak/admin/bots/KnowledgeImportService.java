package uz.zyrak.admin.bots;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import uz.zyrak.admin.bots.BotKnowledgeItem.KnowledgeCategory;
import uz.zyrak.admin.bots.BotKnowledgeItem.KnowledgeSource;
import uz.zyrak.admin.dto.AdminDtos.ImportJobStatusDto;
import uz.zyrak.admin.dto.AdminDtos.ImportRowErrorDto;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Async bulk knowledge import for Excel, CSV, and JSON files.
 *
 * Flow:
 *   1. Controller calls startImport() — validates file size, stores bytes, returns jobId immediately.
 *   2. processAsync() runs on botBackgroundExecutor virtual thread.
 *   3. Frontend polls GET /knowledge/import/{jobId} for status.
 *   4. Completed jobs are held in memory for 10 minutes, then evicted.
 *
 * Column standard (Excel / CSV):
 *   Required: key, value, category
 *   Optional: expires_at (ISO 8601 date: yyyy-MM-dd or full OffsetDateTime)
 *
 * JSON standard:
 *   Array of objects: [{"key":"...","value":"...","category":"PRODUCT","expires_at":null}]
 */
@Slf4j
@Service
public class KnowledgeImportService {

    private final BotKnowledgeService knowledgeService;
    private final ObjectMapper objectMapper;
    private final int maxRows;

    private static final int MAX_ERRORS_REPORTED = 50;
    private static final long JOB_TTL_MS = 10 * 60 * 1000L;

    private final ConcurrentHashMap<String, ImportJob> jobs = new ConcurrentHashMap<>();

    public KnowledgeImportService(
            BotKnowledgeService knowledgeService,
            ObjectMapper objectMapper,
            @Value("${bot.knowledge.import.max-rows:1000}") int maxRows
    ) {
        this.knowledgeService = knowledgeService;
        this.objectMapper = objectMapper;
        this.maxRows = maxRows;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public String startImport(Long botId, Long ownerId, byte[] fileBytes,
                              String filename, KnowledgeCategory defaultCategory) {
        String jobId = UUID.randomUUID().toString();
        ImportJob job = new ImportJob(jobId, botId, ownerId, fileBytes,
                filename, defaultCategory, OffsetDateTime.now());
        jobs.put(jobId, job);
        log.info("[KBImport] Job {} started: bot={} file={} size={}b",
                jobId, botId, filename, fileBytes.length);
        processAsync(jobId);
        return jobId;
    }

    public ImportJobStatusDto getStatus(String jobId) {
        ImportJob job = jobs.get(jobId);
        if (job == null) return null;
        evictExpiredJobs();
        return job.toDto();
    }

    // ── Async processing ──────────────────────────────────────────────────────

    @Async("botBackgroundExecutor")
    public void processAsync(String jobId) {
        ImportJob job = jobs.get(jobId);
        if (job == null) return;

        job.status = "PROCESSING";
        log.info("[KBImport] Job {} processing started", jobId);

        try {
            List<RawImportRow> rows = parse(job.fileBytes, job.filename, job.defaultCategory);
            job.total = rows.size();

            if (rows.size() > maxRows) {
                log.warn("[KBImport] Job {} truncated from {} to {} rows", jobId, rows.size(), maxRows);
                rows = rows.subList(0, maxRows);
                job.total = maxRows;
            }

            for (RawImportRow row : rows) {
                if (!row.errors.isEmpty()) {
                    job.failed++;
                    if (job.errors.size() < MAX_ERRORS_REPORTED) {
                        row.errors.forEach(e -> job.errors.add(
                                new ImportRowErrorDto(row.rowNum, row.key, e)));
                    }
                    continue;
                }

                try {
                    BotKnowledgeItem existing = findExisting(job.botId, row.key);
                    if (existing != null
                            && existing.getItemValue().equals(row.value)
                            && existing.getCategory() == row.category
                            && Objects.equals(existing.getExpiresAt(), row.expiresAt)) {
                        job.skipped++;
                        continue;
                    }

                    knowledgeService.upsertItemWithExpiry(
                            job.botId, job.ownerId,
                            row.category, row.key, row.value,
                            row.expiresAt, KnowledgeSource.IMPORT);
                    job.imported++;

                } catch (Exception e) {
                    job.failed++;
                    if (job.errors.size() < MAX_ERRORS_REPORTED) {
                        job.errors.add(new ImportRowErrorDto(row.rowNum, row.key,
                                "Save failed: " + e.getMessage()));
                    }
                }
            }

            job.status = "COMPLETED";
            job.completedAt = OffsetDateTime.now();
            log.info("[KBImport] Job {} done: imported={} skipped={} failed={}",
                    jobId, job.imported, job.skipped, job.failed);

        } catch (Exception e) {
            job.status = "FAILED";
            job.errorMessage = e.getMessage();
            job.completedAt = OffsetDateTime.now();
            log.error("[KBImport] Job {} failed: {}", jobId, e.getMessage());
        }
    }

    // ── Parsers ───────────────────────────────────────────────────────────────

    private List<RawImportRow> parse(byte[] bytes, String filename, KnowledgeCategory defaultCategory)
            throws Exception {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".xlsx") || lower.endsWith(".xls")) {
            return parseExcel(bytes, defaultCategory);
        }
        if (lower.endsWith(".csv")) {
            return parseCsv(bytes, defaultCategory);
        }
        if (lower.endsWith(".json")) {
            return parseJson(bytes, defaultCategory);
        }
        throw new IllegalArgumentException(
                "Unsupported file type. Upload .xlsx, .csv, or .json");
    }

    private List<RawImportRow> parseExcel(byte[] bytes, KnowledgeCategory defaultCategory)
            throws Exception {
        List<RawImportRow> rows = new ArrayList<>();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return rows;

            Map<String, Integer> headers = readHeaders(headerRow);
            validateRequiredHeaders(headers);

            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null || isBlankRow(row)) continue;
                rows.add(parseExcelRow(row, headers, defaultCategory, i + 1));
            }
        }
        return rows;
    }

    private List<RawImportRow> parseCsv(byte[] bytes, KnowledgeCategory defaultCategory)
            throws Exception {
        List<RawImportRow> rows = new ArrayList<>();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8));

        String headerLine = reader.readLine();
        if (headerLine == null) return rows;

        char sep = headerLine.contains(";") ? ';' : ',';
        List<String> headers = splitCsv(headerLine, sep);
        Map<String, Integer> headerMap = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            headerMap.put(headers.get(i).trim().toLowerCase(), i);
        }
        validateRequiredHeaders(headerMap);

        String line;
        int rowNum = 2;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) { rowNum++; continue; }
            List<String> cells = splitCsv(line, sep);
            rows.add(parseCsvRow(cells, headerMap, defaultCategory, rowNum));
            rowNum++;
        }
        return rows;
    }

    private List<RawImportRow> parseJson(byte[] bytes, KnowledgeCategory defaultCategory)
            throws Exception {
        List<RawImportRow> rows = new ArrayList<>();
        JsonNode root = objectMapper.readTree(bytes);
        if (!root.isArray()) {
            throw new IllegalArgumentException("JSON must be an array of objects");
        }
        for (int i = 0; i < root.size(); i++) {
            rows.add(parseJsonNode(root.get(i), defaultCategory, i + 1));
        }
        return rows;
    }

    // ── Row parsers ───────────────────────────────────────────────────────────

    private RawImportRow parseExcelRow(Row row, Map<String, Integer> headers,
                                       KnowledgeCategory defaultCategory, int rowNum) {
        String key   = cellString(row, headers.get("key"));
        String value = cellString(row, headers.get("value"));
        String cat   = cellString(row, headers.getOrDefault("category", -1));
        String exp   = cellString(row, headers.getOrDefault("expires_at", -1));
        return buildRow(rowNum, key, value, cat, exp, defaultCategory);
    }

    private RawImportRow parseCsvRow(List<String> cells, Map<String, Integer> headers,
                                     KnowledgeCategory defaultCategory, int rowNum) {
        String key   = getCell(cells, headers.get("key"));
        String value = getCell(cells, headers.get("value"));
        String cat   = getCell(cells, headers.getOrDefault("category", -1));
        String exp   = getCell(cells, headers.getOrDefault("expires_at", -1));
        return buildRow(rowNum, key, value, cat, exp, defaultCategory);
    }

    private RawImportRow parseJsonNode(JsonNode node, KnowledgeCategory defaultCategory, int rowNum) {
        String key   = nodeStr(node, "key");
        String value = nodeStr(node, "value");
        String cat   = nodeStr(node, "category");
        String exp   = nodeStr(node, "expires_at");
        return buildRow(rowNum, key, value, cat, exp, defaultCategory);
    }

    private RawImportRow buildRow(int rowNum, String key, String value,
                                  String catStr, String expiresAtStr,
                                  KnowledgeCategory defaultCategory) {
        RawImportRow row = new RawImportRow(rowNum, key);
        List<String> errors = new ArrayList<>();

        if (key == null || key.isBlank()) {
            errors.add("key is required");
        } else if (key.length() > 300) {
            errors.add("key exceeds 300 character limit");
        }

        if (value == null || value.isBlank()) {
            errors.add("value is required");
        }

        KnowledgeCategory category = null;
        if (catStr != null && !catStr.isBlank()) {
            category = parseCategory(catStr);
            if (category == null) {
                errors.add("unknown category '" + catStr + "' — valid values: PRODUCT, FAQ, POLICY, CONTACT, HOURS");
            }
        } else if (defaultCategory != null) {
            category = defaultCategory;
        } else {
            errors.add("category is required (or set defaultCategory parameter)");
        }

        OffsetDateTime expiresAt = null;
        if (expiresAtStr != null && !expiresAtStr.isBlank()) {
            expiresAt = parseExpiry(expiresAtStr);
            if (expiresAt == null) {
                errors.add("invalid expires_at format — use yyyy-MM-dd or ISO 8601");
            }
        }

        row.value     = value;
        row.category  = category;
        row.expiresAt = expiresAt;
        row.errors    = errors;
        return row;
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Map<String, Integer> readHeaders(Row row) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (Cell cell : row) {
            String header = cell.getStringCellValue().trim().toLowerCase();
            map.put(header, cell.getColumnIndex());
        }
        return map;
    }

    private void validateRequiredHeaders(Map<String, Integer> headers) {
        List<String> missing = new ArrayList<>();
        if (!headers.containsKey("key"))   missing.add("key");
        if (!headers.containsKey("value")) missing.add("value");
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(
                    "Missing required columns: " + String.join(", ", missing));
        }
    }

    private String cellString(Row row, Integer colIndex) {
        if (colIndex == null || colIndex < 0) return null;
        Cell cell = row.getCell(colIndex);
        if (cell == null) return null;
        return switch (cell.getCellType()) {
            case STRING  -> cell.getStringCellValue().trim();
            case NUMERIC -> String.valueOf((long) cell.getNumericCellValue());
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default      -> null;
        };
    }

    private boolean isBlankRow(Row row) {
        for (Cell cell : row) {
            if (cell.getCellType() != CellType.BLANK) return false;
        }
        return true;
    }

    private List<String> splitCsv(String line, char sep) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == sep && !inQuotes) {
                result.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        result.add(current.toString().trim());
        return result;
    }

    private String getCell(List<String> cells, Integer index) {
        if (index == null || index < 0 || index >= cells.size()) return null;
        String val = cells.get(index).trim();
        return val.isEmpty() ? null : val;
    }

    private String nodeStr(JsonNode node, String field) {
        JsonNode n = node.get(field);
        if (n == null || n.isNull()) return null;
        return n.asText().trim();
    }

    private KnowledgeCategory parseCategory(String raw) {
        try {
            return KnowledgeCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private OffsetDateTime parseExpiry(String raw) {
        String clean = raw.trim();
        try {
            return OffsetDateTime.parse(clean);
        } catch (DateTimeParseException ignored) {}
        try {
            return java.time.LocalDate.parse(clean)
                    .atStartOfDay(java.time.ZoneOffset.UTC)
                    .toOffsetDateTime();
        } catch (DateTimeParseException ignored) {}
        return null;
    }

    private BotKnowledgeItem findExisting(Long botId, String key) {
        if (key == null) return null;
        try {
            return knowledgeService.findByBotIdAndKey(botId, key);
        } catch (Exception e) {
            return null;
        }
    }

    private void evictExpiredJobs() {
        long cutoff = System.currentTimeMillis() - JOB_TTL_MS;
        jobs.entrySet().removeIf(e -> {
            ImportJob job = e.getValue();
            return job.completedAt != null
                    && job.completedAt.toInstant().toEpochMilli() < cutoff;
        });
    }

    // ── Internal types ────────────────────────────────────────────────────────

    private static class ImportJob {
        final String jobId;
        final Long botId;
        final Long ownerId;
        final byte[] fileBytes;
        final String filename;
        final KnowledgeCategory defaultCategory;
        final OffsetDateTime startedAt;

        volatile String status = "QUEUED";
        volatile int imported = 0;
        volatile int skipped  = 0;
        volatile int failed   = 0;
        volatile int total    = 0;
        volatile String errorMessage;
        volatile OffsetDateTime completedAt;
        final List<ImportRowErrorDto> errors = Collections.synchronizedList(new ArrayList<>());

        ImportJob(String jobId, Long botId, Long ownerId, byte[] fileBytes,
                  String filename, KnowledgeCategory defaultCategory, OffsetDateTime startedAt) {
            this.jobId           = jobId;
            this.botId           = botId;
            this.ownerId         = ownerId;
            this.fileBytes       = fileBytes;
            this.filename        = filename;
            this.defaultCategory = defaultCategory;
            this.startedAt       = startedAt;
        }

        ImportJobStatusDto toDto() {
            return new ImportJobStatusDto(
                    jobId, status, imported, skipped, failed, total,
                    List.copyOf(errors), errorMessage, startedAt, completedAt);
        }
    }

    private static class RawImportRow {
        final int rowNum;
        final String key;
        String value;
        KnowledgeCategory category;
        OffsetDateTime expiresAt;
        List<String> errors = new ArrayList<>();

        RawImportRow(int rowNum, String key) {
            this.rowNum = rowNum;
            this.key    = key;
        }
    }
}