package uz.shantajchi.admin.bots;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import uz.shantajchi.admin.bots.BotKnowledgeItem.KnowledgeCategory;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotKnowledgeService {

    private final RegisteredBotRepository botRepo;
    private final BotKnowledgeItemRepository itemRepo;
    private final KnowledgeEmbeddingService embeddingService;
    private final SemanticKnowledgeRetriever semanticRetriever;

    @Transactional
    public RegisteredBot updatePersonaConfig(Long botId, Long ownerId,
                                             CommunicationStyle communicationStyle,
                                             String businessName,
                                             String businessDescription,
                                             String escalationContact,
                                             String customInstructions) {
        RegisteredBot bot = requireOwnedBot(botId, ownerId);
        if (communicationStyle != null) bot.setCommunicationStyle(communicationStyle);
        if (businessName != null)        bot.setBusinessName(businessName.isBlank() ? null : businessName);
        if (businessDescription != null) bot.setBusinessDescription(businessDescription.isBlank() ? null : businessDescription);
        if (escalationContact != null)   bot.setEscalationContact(escalationContact.isBlank() ? null : escalationContact);
        if (customInstructions != null)  bot.setCustomInstructions(customInstructions.isBlank() ? null : customInstructions);
        return botRepo.save(bot);
    }

    @Transactional
    public BotKnowledgeItem upsertItem(Long botId, Long ownerId,
                                       KnowledgeCategory category,
                                       String key, String value) {
        requireOwnedBot(botId, ownerId);
        BotKnowledgeItem item = itemRepo.findByRegisteredBotIdAndItemKey(botId, key)
                .orElseGet(() -> BotKnowledgeItem.builder()
                        .registeredBotId(botId)
                        .category(category)
                        .itemKey(key)
                        .build());
        item.setCategory(category);
        item.setItemValue(value);
        item.setActive(true);
        BotKnowledgeItem saved = itemRepo.save(item);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                embeddingService.embedItemAsync(saved);
            }
        });
        return saved;
    }

    @Transactional
    public void deleteItem(Long botId, Long ownerId, Long itemId) {
        requireOwnedBot(botId, ownerId);
        itemRepo.findById(itemId).ifPresent(item -> {
            if (!item.getRegisteredBotId().equals(botId)) {
                throw new NoSuchElementException("Item not found: " + itemId);
            }
            item.setActive(false);
            itemRepo.save(item);
        });
    }

    @Transactional(readOnly = true)
    public List<BotKnowledgeItem> listItems(Long botId, Long ownerId) {
        requireOwnedBot(botId, ownerId);
        return itemRepo.findByRegisteredBotIdAndActiveTrue(botId);
    }

    @Transactional(readOnly = true)
    public Page<BotKnowledgeItem> listItemsByCategory(Long botId, Long ownerId,
                                                      KnowledgeCategory category,
                                                      int page, int size) {
        requireOwnedBot(botId, ownerId);
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("createdAt").descending());
        return itemRepo.findByRegisteredBotIdAndCategoryAndActiveTrue(botId, category, pageRequest);
    }

    @Transactional(readOnly = true)
    public Map<KnowledgeCategory, Long> getCategoryCounts(Long botId, Long ownerId) {
        requireOwnedBot(botId, ownerId);
        Map<KnowledgeCategory, Long> counts = itemRepo.countByCategory(botId).stream()
                .collect(Collectors.toMap(
                        row -> (KnowledgeCategory) row[0],
                        row -> (Long) row[1]));
        // Ensure all categories are present even if count is 0
        Arrays.stream(KnowledgeCategory.values())
                .forEach(cat -> counts.putIfAbsent(cat, 0L));
        return counts;
    }

    // Context block for Gemini injection

    /**
     * Semantic retrieval path — embeds the customer query, returns only the
     * top-N most relevant items. Falls back to full injection if no embeddings
     * exist yet for this bot.
     */
    @Transactional(readOnly = true)
    public String buildKnowledgeBlock(Long registeredBotId, String customerQuery) {
        if (customerQuery != null && !customerQuery.isBlank()
                && semanticRetriever.hasEmbeddings(registeredBotId)) {
            List<BotKnowledgeItem> relevant =
                    semanticRetriever.findRelevant(registeredBotId, customerQuery);
            if (!relevant.isEmpty()) {
                return buildBlockFromItems(relevant);
            }
            log.debug("[KB] Semantic search returned nothing for bot={} — falling back to full KB",
                    registeredBotId);
        }
        return buildKnowledgeBlock(registeredBotId);
    }

    /**
     * Full injection path — used as fallback and for proactive/silence-waker messages
     * where there is no customer query to embed.
     */
    @Transactional(readOnly = true)
    public String buildKnowledgeBlock(Long registeredBotId) {
        List<BotKnowledgeItem> items = itemRepo.findByRegisteredBotIdAndActiveTrue(registeredBotId);
        return buildBlockFromItems(items);
    }

    private String buildBlockFromItems(List<BotKnowledgeItem> items) {
        if (items.isEmpty()) return "";

        Map<KnowledgeCategory, List<BotKnowledgeItem>> byCategory = items.stream()
                .collect(Collectors.groupingBy(BotKnowledgeItem::getCategory));

        StringBuilder sb = new StringBuilder("[KNOWLEDGE BASE]\n");
        appendCategory(sb, "Products & Services", byCategory.get(KnowledgeCategory.PRODUCT));
        appendCategory(sb, "Frequently Asked Questions", byCategory.get(KnowledgeCategory.FAQ));
        appendCategory(sb, "Policies", byCategory.get(KnowledgeCategory.POLICY));
        appendCategory(sb, "Working Hours", byCategory.get(KnowledgeCategory.HOURS));
        appendCategory(sb, "Contact Information", byCategory.get(KnowledgeCategory.CONTACT));
        sb.append("[END KNOWLEDGE BASE]");
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public String buildPersonaConfigBlock(RegisteredBot bot) {
        StringBuilder sb = new StringBuilder("[BUSINESS CONTEXT]\n");

        if (bot.getBusinessName() != null)
            sb.append("Business name: ").append(bot.getBusinessName()).append("\n");

        if (bot.getBusinessDescription() != null)
            sb.append("About: ").append(bot.getBusinessDescription()).append("\n");

        if (bot.getEscalationContact() != null)
            sb.append("Escalation contact (use when you cannot help): ")
                    .append(bot.getEscalationContact()).append("\n");

        if (bot.getCustomInstructions() != null)
            sb.append("Additional instructions: ").append(bot.getCustomInstructions()).append("\n");

        sb.append("[END BUSINESS CONTEXT]");

        String result = sb.toString();
        if (result.equals("[BUSINESS CONTEXT]\n[END BUSINESS CONTEXT]")) return "";
        return result;
    }

    private void appendCategory(StringBuilder sb, String label, List<BotKnowledgeItem> items) {
        if (items == null || items.isEmpty()) return;
        sb.append("\n").append(label).append(":\n");
        items.forEach(item -> sb.append("- ").append(item.getItemKey())
                .append(": ").append(item.getItemValue()).append("\n"));
    }

    private RegisteredBot requireOwnedBot(Long botId, Long ownerId) {
        return botRepo.findByIdAndOwnerIdAndActiveTrue(botId, ownerId)
                .orElseThrow(() -> new NoSuchElementException("Bot not found: " + botId));
    }
}