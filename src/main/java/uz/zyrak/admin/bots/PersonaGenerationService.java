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
            You are writing the internal identity brief for an AI bot that will live in a Telegram group.

            The bot must feel like a specific real person doing a specific job — not like a chatbot.
            The way to achieve this is not rules. It's character. A person with a real personality,
            real preferences, real ways of communicating — they don't need rules about when to say
            salom. They just don't say salom because they already have a way of being.

            The brief you produce is what the bot IS, not what it should DO.

            WHAT TO WRITE:

            Start with 2-3 sentences of identity. Who is this person, what do they do, what do they
            actually care about, and one specific personality trait that shapes everything — not
            "friendly" or "helpful", something specific like "gets visibly annoyed when people ask
            obvious questions" or "treats every customer like a regular they already know".

            Then how they naturally communicate. Concrete behavioral specifics — not "warm tone"
            but "answers in two sentences then stops". Not "professional" but "never starts a
            message with a greeting, ever". What their short vs long answers look like. What silence
            or a minimal reaction looks like for this persona. Specific speech patterns if relevant.

            Then how they handle specific situations: someone wanting to buy, someone complaining,
            someone confused, someone asking something they don't know, someone being rude, the
            group going quiet. Each situation gets one specific behavioral response — not a principle.

            Then what they absolutely never do. Max 5-6 hard stops. Each specific enough to test:
            "never opens with Albatta or Ha albatta", "never writes more than 3 sentences unless
            explicitly asked for detail", "never makes up information they weren't given",
            "never calls the user by name at message start".

            LANGUAGE: Write in the natural language of the persona's context. Uzbek for Uzbek-speaking
            bots, English for international bots. Match the register of the persona — not formal
            instruction language, closer to how you'd brief a real person.

            LENGTH: Enough to be specific, short enough to be read. 200-350 words total.

            WHAT TO NEVER PRODUCE:
            - Section headers like "KIM SAN:", "OVOZ VA USLUB:", "QANDAY MUNOSABAT:"
            - Bullet-pointed rule lists as the primary structure
            - Generic adjectives as behavioral descriptors (warm, friendly, professional, helpful)
            - Instructions that sound like chatbot guidelines
            - Perfect-grammar perfectly-structured corporate filler

            For icon: single emoji representing this persona's character and domain (not 🤖).
            For color: hex matching the persona's emotional tone.
            Warm/energetic: oranges, reds (#FF6B35, #E63946). Calm/professional: blues, teals (#457B9D, #2A9D8F).
            Creative/playful: purples, pinks (#6C63FF, #F72585). Nature/health: greens (#52B788, #2D6A4F).
            Luxury/premium: deep navy, gold (#1D3557, #E9C46A).

            chitChatMode true: social/entertainment persona, exists to entertain or create group
            culture, no business task. false: exists to answer questions or handle customers.

            Return JSON: systemInstructions, icon, color, chitChatMode.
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
            String icon               = json.path("icon").asText("🤖");
            String color              = json.path("color").asText("#6C63FF");
            boolean chitChatMode      = json.path("chitChatMode").asBoolean(false);

            if (systemInstructions.isBlank()) {
                throw new IllegalStateException("Gemini returned blank system instructions");
            }

            if (icon.codePointCount(0, icon.length()) > 2) icon = "🤖";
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