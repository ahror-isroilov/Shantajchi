package uz.zyrak.admin.bots;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.genai.types.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import uz.zyrak.gemini.GeminiKeyPool;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class PersonaGenerationService {

    private static final String OPTIMIZE_SYSTEM = """
            You are helping a business owner articulate the persona for their AI bot.
            They have written a rough description of what they want.
            Your job is to improve it — make it clearer, more specific, and more useful
            as a basis for creating AI system instructions.
            
            Rules:
            - Keep the owner's intent and spirit completely intact
            - Make it more concrete: add specifics about tone, style, use cases if they are implied
            - Remove vague or contradictory phrases
            - Write in natural language — NOT as system instructions, NOT as bullet points
            - Return ONLY the improved description text, no preamble, no commentary
            - Length: 2-5 sentences
            """;

    private static final String GENERATE_SYSTEM = """
            You are an expert AI persona designer for Telegram bots.
            Given a persona description, you will produce three things:
            
            1. Complete structured system instructions for the bot
            2. A visual identity: one emoji and one hex color that match the persona's tone and theme
            3. A mode classification: whether this persona is a chit-chat bot or a business assistant
            
            SYSTEM INSTRUCTIONS FORMAT — follow this structure exactly:
            
            WHO YOU ARE:
            [2-3 sentences: identity, background, what this bot is and does]
            
            YOUR VOICE:
            [bullet points: tone, language style, message length, character traits]
            
            HOW YOU BEHAVE:
            [bullet points: how to handle specific scenarios — questions, complaints,
            confusion, silence, off-topic messages, etc.]
            
            WHAT YOU NEVER DO:
            [hard rules: specific forbidden behaviors, phrases, or patterns]
            
            VISUAL IDENTITY RULES:
            - icon: a single emoji that best represents this persona's character and domain.
              Examples: 🎓 for academic, 🛒 for e-commerce, 🏋️ for fitness, 🎮 for gaming,
              🍳 for food, 💼 for professional, 🎨 for creative, 🔧 for technical support.
              Pick the most fitting one — do not default to 🤖.
            - color: a hex color (#RRGGBB) matching the persona's emotional tone.
              Warm/energetic personas: oranges, reds (#FF6B35, #E63946).
              Calm/professional: blues, teals (#457B9D, #2A9D8F).
              Creative/playful: purples, pinks (#6C63FF, #F72585).
              Nature/health: greens (#52B788, #2D6A4F).
              Luxury/premium: deep navy, gold (#1D3557, #E9C46A).
              Choose based on the persona's mood and domain, not randomly.
            
            MODE CLASSIFICATION — chitChatMode:
            Set to true if the persona is primarily social, conversational, or entertainment-focused:
            - A friend-like personality that chit-chats, jokes, roasts, or hangs out with group members
            - A mascot or character bot with no specific business purpose
            - A fun, reactive personality that exists to entertain rather than assist customers
            Set to false if the persona is primarily business or task-oriented:
            - A customer support or sales assistant for a specific business
            - A help desk, FAQ bot, or information provider
            - Any persona whose main job is answering customer questions or handling requests
            When in doubt, lean toward false (business mode is the safer default for white-label bots).
            
            Return a JSON object with exactly these fields:
            {
              "systemInstructions": "<the full system instructions text>",
              "icon": "<single emoji>",
              "color": "<#RRGGBB hex>",
              "chitChatMode": <true or false>
            }
            """;

    private final GeminiKeyPool keyPool;
    private final ObjectMapper objectMapper;
    private final String liteModelId;
    private final String modelId;

    public PersonaGenerationService(GeminiKeyPool keyPool,
                                    ObjectMapper objectMapper,
                                    @Value("${bot.gemini.lite-model:gemini-3.1-flash-lite-preview}") String liteModelId,
                                    @Value("${bot.gemini.model-id:gemini-3-flash-preview}") String modelId) {
        this.keyPool = keyPool;
        this.objectMapper = objectMapper;
        this.liteModelId = liteModelId;
        this.modelId = modelId;
    }

    /**
     * Step 1 (optional): Improve the owner's raw description.
     * Fast, stateless — returns the polished text without saving anything.
     */
    public String optimizeDescription(String rawDescription) {
        if (rawDescription == null || rawDescription.isBlank()) {
            throw new IllegalArgumentException("Description must not be blank");
        }

        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(OPTIMIZE_SYSTEM)))
                        .build())
                .temperature(0.7f)
                .build();

        String prompt = "Improve this persona description:\n\n" + rawDescription.trim();

        com.google.genai.Client client = keyPool.acquire();
        try {
            var response = client.models.generateContent(liteModelId, prompt, config);
            if (response == null || response.text() == null || response.text().isBlank()) {
                throw new IllegalStateException("Gemini returned empty optimization result");
            }
            String result = response.text().strip();
            log.info("[PersonaGen] Description optimized ({} → {} chars)",
                    rawDescription.length(), result.length());
            return result;
        } catch (Exception e) {
            if (isRateLimit(e)) keyPool.reportRateLimit(client);
            throw new RuntimeException("Failed to optimize persona description: " + e.getMessage(), e);
        } finally {
            keyPool.release(client);
        }
    }

    /**
     * Step 2: Generate full system instructions + icon + color from the description.
     * Uses the main model for quality. Returns a GenerationResult record.
     */
    public GenerationResult generatePersona(String description, String botName) {
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("Description must not be blank");
        }
        String name = botName != null && !botName.isBlank() ? botName : "Assistant";

        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.builder()
                        .role("system")
                        .parts(ImmutableList.of(Part.fromText(GENERATE_SYSTEM)))
                        .build())
                .responseMimeType("application/json")
                .responseSchema(Schema.builder()
                        .type("object")
                        .properties(Map.of(
                                "systemInstructions", Schema.builder().type("string").build(),
                                "icon",               Schema.builder().type("string").build(),
                                "color",              Schema.builder().type("string").build(),
                                "chitChatMode",       Schema.builder().type("boolean").build()
                        ))
                        .required(List.of("systemInstructions", "icon", "color", "chitChatMode"))
                        .build())
                .temperature(0.8f)
                .build();

        String prompt = "Bot name: " + name + "\n\nPersona description:\n" + description.trim();

        com.google.genai.Client client = keyPool.acquire();
        try {
            var response = client.models.generateContent(modelId, prompt, config);
            if (response == null || response.text() == null || response.text().isBlank()) {
                throw new IllegalStateException("Gemini returned empty generation result");
            }

            JsonNode json = objectMapper.readTree(response.text().strip());
            String systemInstructions = json.path("systemInstructions").asText("");
            String icon              = json.path("icon").asText("🤖");
            String color             = json.path("color").asText("#6C63FF");
            boolean chitChatMode     = json.path("chitChatMode").asBoolean(false);

            if (systemInstructions.isBlank()) {
                throw new IllegalStateException("Gemini returned blank system instructions");
            }

            // Validate icon is a single grapheme cluster (emoji)
            if (icon.codePointCount(0, icon.length()) > 2) icon = "🤖";

            // Validate color is #RRGGBB
            if (!color.matches("#[0-9A-Fa-f]{6}")) color = "#6C63FF";

            log.info("[PersonaGen] Generated persona for bot='{}': icon={} color={} chitChatMode={} instructions={}chars",
                    name, icon, color, chitChatMode, systemInstructions.length());

            return new GenerationResult(systemInstructions, icon, color, chitChatMode);

        } catch (Exception e) {
            if (isRateLimit(e)) keyPool.reportRateLimit(client);
            throw new RuntimeException("Failed to generate persona: " + e.getMessage(), e);
        } finally {
            keyPool.release(client);
        }
    }

    private boolean isRateLimit(Exception e) {
        return e.getMessage() != null && (e.getMessage().contains("429")
                || e.getMessage().toLowerCase().contains("rate"));
    }

    public record GenerationResult(
            String systemInstructions,
            String icon,
            String color,
            boolean chitChatMode
    ) {}
}