package uz.zyrak.service;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import uz.zyrak.admin.bots.BotContext;
import uz.zyrak.admin.subscription.SubscriptionPlan;
import uz.zyrak.admin.subscription.SubscriptionService;
import uz.zyrak.bot.service.ContextAssemblyService;
import uz.zyrak.bot.tools.GroupToolSettings;
import uz.zyrak.bot.tools.ToolDefinitions;
import uz.zyrak.bot.tools.ToolExecutor;
import uz.zyrak.gemini.GeminiCircuitBreaker;
import uz.zyrak.gemini.GeminiKeyPool;
import uz.zyrak.gemini.TokenBudgetExceededException;
import uz.zyrak.gemini.TokenUsageTracker;
import uz.zyrak.group.repository.GroupRepository;
import uz.zyrak.service.DecisionEngine.TriggerReason;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

@Slf4j
@Service
public class GeminiService {

    private final GeminiKeyPool keyPool;
    private final ContextAssemblyService contextAssembly;
    private final TokenUsageTracker tokenUsageTracker;
    private final SubscriptionService subscriptionService;
    private final GroupRepository groupRepository;
    private final ToolDefinitions toolDefinitions;
    private final ToolExecutor toolExecutor;
    private final String modelId;
    private final Executor executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * ToolConfig shared by all mixed-tool requests.
     * includeServerSideToolInvocations=true is required by the Gemini API whenever
     * a built-in tool (GoogleSearch) and function-calling tools are combined in the
     * same request. Without it the API returns HTTP 400:
     * "Please enable tool_config.include_server_side_tool_invocations to use
     * Built-in tools with Function calling."
     */
    private static final ToolConfig MIXED_TOOL_CONFIG = ToolConfig.builder()
            .includeServerSideToolInvocations(true)
            .functionCallingConfig(
                    FunctionCallingConfig.builder()
                            .build()
            )
            .build();

    // The SDK's Automatic Function Calling cannot coexist with built-in tools (GoogleSearch),
    // so it auto-disables and logs a warning. We handle function calls manually, so disable AFC
    // explicitly to silence the warning.
    private static final AutomaticFunctionCallingConfig AFC_DISABLED =
            AutomaticFunctionCallingConfig.builder().disable(true).build();

    public GeminiService(
            GeminiKeyPool keyPool,
            ContextAssemblyService contextAssembly,
            TokenUsageTracker tokenUsageTracker,
            SubscriptionService subscriptionService,
            GroupRepository groupRepository,
            ToolDefinitions toolDefinitions,
            ToolExecutor toolExecutor,
            @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId
    ) {
        this.keyPool = keyPool;
        this.contextAssembly = contextAssembly;
        this.tokenUsageTracker = tokenUsageTracker;
        this.subscriptionService = subscriptionService;
        this.groupRepository = groupRepository;
        this.toolDefinitions = toolDefinitions;
        this.toolExecutor = toolExecutor;
        this.modelId = modelId;
        log.info("[Gemini] Service initialised with model={} keyCount={}", modelId, keyPool.size());
    }

    public CompletableFuture<String> generateReply(Long groupId, String chatId,
                                                   String senderName, Long senderId,
                                                   String userMessage, BotContext ctx) {
        return generateReply(groupId, chatId, senderName, senderId, userMessage, ctx, null);
    }

    /**
     * Generates a reply with optional tool execution support.
     * When triggerMsg is provided and ctx has tool settings, Gemini function calling is enabled.
     */
    public CompletableFuture<String> generateReply(Long groupId, String chatId,
                                                   String senderName, Long senderId,
                                                   String userMessage, BotContext ctx,
                                                   Message triggerMsg) {
        log.info("[Gemini] Reply. group={} sender={} user_id={}", groupId, senderName, senderId);
        Long botId = ctx != null ? ctx.registeredBotId() : null;
        checkCooldown(groupId, botId);
        String systemPrompt = contextAssembly.assembleForReply(groupId, chatId, senderName, senderId, userMessage, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                .build());

        // Build config with tools if enabled
        GroupToolSettings toolSettings = ctx != null ? ctx.toolSettings() : null;
        GenerateContentConfig config = buildConfigWithTools(systemPrompt, toolSettings);

        return CompletableFuture.supplyAsync(
                () -> callGeminiWithToolSupport(modelId, contents, config,
                        groupId, botId, ctx, triggerMsg, chatId), executor);
    }

    /**
     * Generates a reply for a private DM conversation with a white-label business bot.
     * Uses assembleForDm which injects a private-chat context marker and skips group-only blocks.
     * The userId serves as both the scope identifier and the context-buffer key.
     */
    public CompletableFuture<String> generateDmReply(Long userId, String senderName,
                                                     String userMessage, BotContext ctx) {
        log.info("[Gemini] DM reply. userId={} sender={} bot=@{}", userId, senderName, ctx != null ? ctx.botUsername() : "?");
        Long botId = ctx != null ? ctx.registeredBotId() : null;
        // DMs use botId for budget enforcement; no groupId in private chats.
        checkCooldown(null, botId);
        String systemPrompt = contextAssembly.assembleForDm(userId, senderName, userMessage, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                .build());
        return CompletableFuture.supplyAsync(
                () -> callGemini(modelId, contents, buildConfig(systemPrompt), null, botId, ctx), executor);
    }

    public CompletableFuture<String> generateReplyWithVideo(Long groupId, String chatId,
                                                            String senderName, Long senderId,
                                                            String userMessage, String youtubeUrl,
                                                            BotContext ctx) {
        log.info("[Gemini] Reply+video. group={} sender={} url={}", groupId, senderName, youtubeUrl);
        Long botId = ctx != null ? ctx.registeredBotId() : null;
        checkCooldown(groupId, botId);
        String systemPrompt = contextAssembly.assembleForReply(groupId, chatId, senderName, senderId, userMessage, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(
                        Part.fromUri(youtubeUrl, "video/mp4"),
                        Part.fromText("[" + senderName + "]: " + userMessage)
                ))
                .build());
        return CompletableFuture.supplyAsync(
                () -> callGemini(modelId, contents, buildConfig(systemPrompt), groupId, botId, ctx), executor);
    }

    public CompletableFuture<String> generateProactive(Long groupId, String chatId,
                                                       TriggerReason reason,
                                                       BotContext ctx) {
        log.info("[Gemini] Proactive. group={} reason={}", groupId, reason);
        Long botId = ctx != null ? ctx.registeredBotId() : null;
        checkCooldown(groupId, botId);
        String systemPrompt = contextAssembly.assembleForProactive(groupId, chatId, reason, ctx);
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("Respond now based on the task in your instructions.")))
                .build());
        return CompletableFuture.supplyAsync(
                () -> callGemini(modelId, contents, buildConfig(systemPrompt), groupId, botId, ctx), executor);
    }

    public CompletableFuture<String> generateCutoffNotice(Long groupId, String chatId,
                                                          String senderName, Long senderId,
                                                          String userMessage, BotContext ctx) {
        log.info("[Gemini] Cutoff notice. group={} sender={} user_id={}", groupId, senderName, senderId);
        Long botId = ctx != null ? ctx.registeredBotId() : null;
        checkCooldown(groupId, botId);
        String systemPrompt = contextAssembly.assembleForReply(groupId, chatId, senderName, senderId, userMessage, ctx);
        String cutoffTask = """
                
                [TASK — what to do right now]
                This user has been sending off-topic messages repeatedly. You must now politely \
                but firmly let them know that you only help with business-related matters, and \
                that you will NOT respond to their messages for the next 15 minutes. \
                Address them by their first name once. \
                If the business has an escalation contact, mention it as the place for non-business \
                matters. Keep it short (1-2 sentences), polite, in your configured voice. \
                Do NOT include any date, time, or apology. Do NOT argue with them.
                [END TASK]""";
        List<Content> contents = List.of(Content.builder()
                .role("user")
                .parts(List.of(Part.fromText("[" + senderName + "]: " + userMessage)))
                .build());
        String fullPrompt = systemPrompt + cutoffTask;
        return CompletableFuture.supplyAsync(
                () -> callGemini(modelId, contents, buildConfig(fullPrompt), groupId, botId, ctx), executor);
    }

    private String callGemini(String model, List<Content> contents, GenerateContentConfig config,
                              Long groupId, Long botId, BotContext ctx) {
        Client client = keyPool.acquire();
        try {
            GenerateContentResponse response = client.models.generateContent(model, contents, config);

            // Circuit breaker — success path
            keyPool.recordSuccess();

            // Record token usage
            response.usageMetadata().ifPresent(meta -> {
                int prompt = meta.promptTokenCount().orElse(0);
                int output = meta.candidatesTokenCount().orElse(0);
                if (prompt > 0 || output > 0) {
                    SubscriptionPlan plan = resolvePlan(groupId, ctx);
                    String keyHash = keyPool.keyHashFor(client);
                    tokenUsageTracker.recordUsage(keyHash, model, groupId, botId, plan, prompt, output);
                    log.debug("[Gemini] Tokens — model={} prompt={} output={} group={} bot={}",
                            model, prompt, output, groupId, botId);
                }
            });

            return extractText(response);
        } catch (Exception e) {
            if (isRateLimitError(e)) {
                // 429 is key-specific — back off this key, don't count as breaker failure
                keyPool.reportRateLimit(client);
                log.warn("[Gemini] Rate limit hit on key, backing off: {}", e.getMessage());
            } else {
                // All other failures count toward circuit breaker
                keyPool.recordFailure();
                log.error("[Gemini] Call failed: {}", e.getMessage());
            }
            throw e;
        } finally {
            keyPool.release(client);
        }
    }

    private void checkCooldown(Long groupId, Long botId) {
        if (tokenUsageTracker.isGroupInCooldown(groupId)) {
            throw new TokenBudgetExceededException("group", groupId);
        }
        if (tokenUsageTracker.isBotInCooldown(botId)) {
            throw new TokenBudgetExceededException("bot", botId);
        }
    }

    private SubscriptionPlan resolvePlan(Long groupId, BotContext ctx) {
        try {
            if (ctx != null && ctx.isWhiteLabel() && ctx.registeredBotId() != null) {
                // White-label bot — plan belongs to the bot owner
                // BotContext doesn't carry ownerId directly, but the bot's groupId
                // corresponds to ctx.lockedGroupId(). We resolve via the group's owner.
                if (ctx.lockedGroupId() != null) {
                    return groupRepository.findByGroupId(ctx.lockedGroupId())
                            .map(g -> subscriptionService.getActivePlan(g.getOwnerId()))
                            .orElse(SubscriptionPlan.FREE);
                }
                return SubscriptionPlan.FREE;
            }
            // Zyrak group — resolve the group owner's actual subscription plan
            if (groupId != null) {
                return groupRepository.findByGroupId(groupId)
                        .map(g -> subscriptionService.getActivePlan(g.getOwnerId()))
                        .orElse(SubscriptionPlan.FREE);
            }
            return SubscriptionPlan.FREE;
        } catch (Exception e) {
            log.warn("[Gemini] resolvePlan failed for group={} bot={}: {}",
                    groupId, ctx != null ? ctx.registeredBotId() : null, e.getMessage());
            return SubscriptionPlan.FREE;
        }
    }

    /**
     * Low-level Gemini call for background services.
     * Now accepts optional groupId/botId so background lite-model calls
     * (ConversationStateService, KnowledgeUpdateService, MoodUpdateService)
     * are counted in per-scope token totals for accurate dashboard display.
     * <p>
     * Background calls use BACKGROUND priority — they don't compete with user replies.
     * They are NOT subject to budget cooldown enforcement (null plan passed to recordUsage).
     */
    public GenerateContentResponse callBackground(String model, String prompt,
                                                  GenerateContentConfig config,
                                                  Long groupId, Long botId) {
        if (!keyPool.circuitState().equals(GeminiCircuitBreaker.State.CLOSED)
                && !keyPool.circuitState().equals(GeminiCircuitBreaker.State.HALF_OPEN)) {
            log.warn("[Gemini] Circuit breaker OPEN — skipping background call");
            return null;
        }
        Client client = keyPool.acquire(GeminiKeyPool.CallPriority.BACKGROUND);
        try {
            List<Content> contents = List.of(Content.builder()
                    .role("user")
                    .parts(List.of(Part.fromText(prompt)))
                    .build());
            GenerateContentResponse response = client.models.generateContent(model, contents, config);
            keyPool.recordSuccess();

            // Track tokens for display — no cooldown enforcement for background calls
            response.usageMetadata().ifPresent(meta -> {
                int p = meta.promptTokenCount().orElse(0);
                int o = meta.candidatesTokenCount().orElse(0);
                if (p > 0 || o > 0) {
                    String keyHash = keyPool.keyHashFor(client);
                    // Pass null plan so budget check is skipped in recordUsage
                    tokenUsageTracker.recordUsage(keyHash, model, groupId, botId, null, p, o);
                }
            });

            return response;
        } catch (Exception e) {
            if (isRateLimitError(e)) {
                keyPool.reportRateLimit(client);
                log.warn("[Gemini] Background call rate limited: {}", e.getMessage());
            } else {
                keyPool.recordFailure();
                log.warn("[Gemini] Background call failed: {}", e.getMessage());
            }
            throw e;
        } finally {
            keyPool.release(client);
        }
    }

    /**
     * Backward-compat overload for callers that don't have scope context.
     */
    public GenerateContentResponse callBackground(String model, String prompt,
                                                  GenerateContentConfig config) {
        return callBackground(model, prompt, config, null, null);
    }

    /**
     * Builds a config with only GoogleSearch — used for all calls that do NOT
     * involve function calling tools (DM replies, proactive, cutoff notices, etc.).
     */
    private GenerateContentConfig buildConfig(String systemPrompt) {
        return GenerateContentConfig.builder()
                .temperature(1.2f)
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(systemPrompt)))
                        .build())
                .tools(List.of(Tool.builder().googleSearch(GoogleSearch.builder().build()).build()))
                .build();
    }

    /**
     * Builds config with Google Search + Gemini function calling tools when enabled.
     *
     * <p>When both a built-in tool (GoogleSearch) and function-calling tools are present
     * in the same request, the Gemini API requires
     * {@code tool_config.include_server_side_tool_invocations = true}. Without it the
     * API returns HTTP 400. We set this via {@link #MIXED_TOOL_CONFIG} only when
     * function tools are actually added; pure-GoogleSearch requests are left unchanged
     * to avoid unnecessary config on simpler calls.
     */
    private GenerateContentConfig buildConfigWithTools(String systemPrompt, GroupToolSettings toolSettings) {
        List<Tool> tools = new ArrayList<>();
        // Always include Google Search
        tools.add(Tool.builder().googleSearch(GoogleSearch.builder().build()).build());

        boolean hasFunctionTools = toolSettings != null && toolSettings.hasAnyToolEnabled();

        if (hasFunctionTools) {
            List<Tool> functionTools = toolDefinitions.buildToolsForGroup(toolSettings);
            tools.addAll(functionTools);
        }

        GenerateContentConfig.Builder builder = GenerateContentConfig.builder()
                .temperature(1.2f)
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(systemPrompt)))
                        .build())
                .tools(tools);

        // includeServerSideToolInvocations is only required (and only valid) when
        // built-in tools and function-calling tools coexist in the same request.
        if (hasFunctionTools) {
            builder.toolConfig(MIXED_TOOL_CONFIG);
            builder.automaticFunctionCalling(AFC_DISABLED);
        }

        return builder.build();
    }

    /**
     * Calls Gemini and processes any tool calls in the response.
     */
    private String callGeminiWithToolSupport(String model, List<Content> contents,
                                             GenerateContentConfig config,
                                             Long groupId, Long botId, BotContext ctx,
                                             Message triggerMsg, String chatId) {
        Client client = keyPool.acquire();
        try {
            GenerateContentResponse response = client.models.generateContent(model, contents, config);
            keyPool.recordSuccess();

            recordTokenUsage(response, client, model, groupId, botId, ctx);

            return processResponseWithTools(response, contents, config, model,
                    triggerMsg, ctx, chatId, groupId, botId);
        } catch (Exception e) {
            if (isRateLimitError(e)) {
                keyPool.reportRateLimit(client);
                log.warn("[Gemini] Rate limit hit on key, backing off: {}", e.getMessage());
            } else {
                keyPool.recordFailure();
                log.error("[Gemini] Call failed: {}", e.getMessage());
            }
            throw e;
        } finally {
            keyPool.release(client);
        }
    }

    private void recordTokenUsage(GenerateContentResponse response, Client client, String model,
                                  Long groupId, Long botId, BotContext ctx) {
        response.usageMetadata().ifPresent(meta -> {
            int prompt = meta.promptTokenCount().orElse(0);
            int output = meta.candidatesTokenCount().orElse(0);
            if (prompt > 0 || output > 0) {
                SubscriptionPlan plan = resolvePlan(groupId, ctx);
                String keyHash = keyPool.keyHashFor(client);
                tokenUsageTracker.recordUsage(keyHash, model, groupId, botId, plan, prompt, output);
            }
        });
    }

    private String processResponseWithTools(GenerateContentResponse response,
                                            List<Content> originalContents,
                                            GenerateContentConfig originalConfig,
                                            String model,
                                            Message triggerMsg, BotContext ctx,
                                            String chatId, Long groupId, Long botId) {
        if (response == null) return "";

        ImmutableList<FunctionCall> toolCalls = response.functionCalls();
        String textResponse = response.text();

        if (toolCalls == null || toolCalls.isEmpty()) {
            return textResponse != null ? textResponse.trim() : "";
        }

        List<Part> functionResponseParts = new ArrayList<>();
        String fallbackText = null;

        for (FunctionCall call : toolCalls) {
            String toolName = call.name().orElse("?");
            log.info("[Gemini] Tool call: {} args={}", toolName, call.args().orElse(null));
            Optional<String> toolOutput = toolExecutor.execute(call, triggerMsg, ctx, chatId);

            // summarize_chat short-circuits with a dedicated follow-up call
            if (toolOutput.isPresent() && toolOutput.get().startsWith("__SUMMARIZE__:")) {
                String rawMessages = toolOutput.get().substring("__SUMMARIZE__:".length());
                return callGeminiForSummary(rawMessages, ctx, groupId, botId);
            }

            if (toolOutput.isPresent()) {
                fallbackText = toolOutput.get();
            }

            Map<String, Object> resp = new HashMap<>();
            resp.put("status", "ok");
            if (toolOutput.isPresent()) {
                resp.put("message", toolOutput.get());
            }
            functionResponseParts.add(Part.builder()
                    .functionResponse(FunctionResponse.builder()
                            .name(toolName)
                            .response(resp)
                            .build())
                    .build());
        }

        // Model already provided text alongside the function call — use it as-is
        if (textResponse != null && !textResponse.isBlank()) {
            return textResponse.trim();
        }

        // Otherwise do a follow-up call so the model produces a natural confirmation in its voice
        String followUpText = followUpAfterTools(response, originalContents, originalConfig,
                model, functionResponseParts, groupId, botId, ctx);
        if (followUpText != null && !followUpText.isBlank()) {
            return followUpText.trim();
        }

        return fallbackText != null ? fallbackText : "";
    }

    /**
     * Sends the model's function call(s) and the executor's responses back to Gemini
     * so it can produce a natural follow-up message. Returns null if the call fails or
     * yields no text.
     */
    private String followUpAfterTools(GenerateContentResponse priorResponse,
                                      List<Content> originalContents,
                                      GenerateContentConfig config,
                                      String model,
                                      List<Part> functionResponseParts,
                                      Long groupId, Long botId, BotContext ctx) {
        Optional<Content> modelTurn = priorResponse.candidates()
                .filter(list -> !list.isEmpty())
                .flatMap(list -> list.get(0).content());
        if (modelTurn.isEmpty()) {
            return null;
        }

        List<Content> followUpContents = new ArrayList<>(originalContents);
        followUpContents.add(modelTurn.get());
        followUpContents.add(Content.builder()
                .role("user")
                .parts(functionResponseParts)
                .build());

        Client client = keyPool.acquire();
        try {
            GenerateContentResponse followUp = client.models.generateContent(model, followUpContents, config);
            keyPool.recordSuccess();
            recordTokenUsage(followUp, client, model, groupId, botId, ctx);
            return followUp.text();
        } catch (Exception e) {
            if (isRateLimitError(e)) {
                keyPool.reportRateLimit(client);
                log.warn("[Gemini] Follow-up call rate limited: {}", e.getMessage());
            } else {
                keyPool.recordFailure();
                log.warn("[Gemini] Follow-up call failed: {}", e.getMessage());
            }
            return null;
        } finally {
            keyPool.release(client);
        }
    }

    /**
     * Follow-up call to summarize raw messages.
     */
    private String callGeminiForSummary(String rawMessages, BotContext ctx,
                                        Long groupId, Long botId) {
        String summaryPrompt = """
                Summarize the following group conversation concisely in the group's language. \
                Highlight key topics, decisions, and who said what. Be brief — 3-5 bullet points max. \
                Use plain text with HTML formatting (<b>bold</b> for emphasis).
                
                """ + rawMessages;

        try {
            GenerateContentResponse summaryResponse = callBackground(
                    modelId, summaryPrompt, buildConfig("You are a helpful assistant."),
                    groupId, botId);
            return summaryResponse != null ? extractText(summaryResponse) : "Xulosa qilishda xatolik yuz berdi";
        } catch (Exception e) {
            log.error("[Gemini] Summary call failed: {}", e.getMessage());
            return "Xulosa qilishda xatolik yuz berdi";
        }
    }

    private String extractText(GenerateContentResponse response) {
        if (response == null) return "";
        String text = response.text();
        return text != null ? text.trim() : "";
    }

    private boolean isRateLimitError(Exception e) {
        String msg = e.getMessage();
        return msg != null && (msg.contains("429") || msg.toLowerCase().contains("rate"));
    }
}