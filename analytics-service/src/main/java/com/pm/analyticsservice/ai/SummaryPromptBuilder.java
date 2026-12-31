package com.pm.analyticsservice.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads the canonical prompt config from /ai/prompt-config.json (shared with eval/benchmark.py)
 * and builds deterministic Ollama /api/chat payloads with evidence-first JSON schema ordering
 * (bullets -> redFlags -> urgency) preserved via LinkedHashMap insertion order.
 */
public final class SummaryPromptBuilder {

  public static final String PROMPT_CONFIG_RESOURCE = "/ai/prompt-config.json";
  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
  private static final PromptConfig CONFIG = loadConfig();

  public record FewShotExample(String noteText, Map<String, Object> response) {
  }

  public record PromptConfig(
      String keyOrder,
      boolean fewShot,
      String systemPrompt,
      List<FewShotExample> fewShotExamples) {
  }

  private SummaryPromptBuilder() {
  }

  public static PromptConfig getLoadedConfig() {
    return CONFIG;
  }

  private static PromptConfig loadConfig() {
    try (InputStream is = SummaryPromptBuilder.class.getResourceAsStream(PROMPT_CONFIG_RESOURCE)) {
      if (is == null) {
        throw new IllegalStateException("Missing prompt config resource: " + PROMPT_CONFIG_RESOURCE);
      }
      JsonNode root = OBJECT_MAPPER.readTree(is);
      String keyOrder = root.path("keyOrder").asText();
      boolean fewShot = root.path("fewShot").asBoolean(false);
      String systemPrompt = root.path("systemPrompt").asText();
      if (!"evidence_first".equals(keyOrder)) {
        throw new IllegalStateException("Unsupported keyOrder in prompt-config.json: " + keyOrder);
      }
      if (systemPrompt == null || systemPrompt.isBlank()) {
        throw new IllegalStateException("systemPrompt must not be blank in prompt-config.json");
      }

      List<FewShotExample> examples = new ArrayList<>();
      for (JsonNode item : root.path("fewShotExamples")) {
        String noteText = item.path("noteText").asText();
        @SuppressWarnings("unchecked")
        Map<String, Object> response =
            OBJECT_MAPPER.convertValue(item.path("response"), LinkedHashMap.class);
        examples.add(new FewShotExample(noteText, orderedExampleResponse(response)));
      }
      return new PromptConfig(keyOrder, fewShot, systemPrompt, List.copyOf(examples));
    } catch (IOException ex) {
      throw new IllegalStateException("Failed to load " + PROMPT_CONFIG_RESOURCE, ex);
    }
  }

  private static Map<String, Object> orderedExampleResponse(Map<String, Object> raw) {
    Map<String, Object> ordered = new LinkedHashMap<>();
    for (String key : List.of("bullets", "redFlags", "urgency")) {
      if (raw.containsKey(key)) {
        ordered.put(key, raw.get(key));
      }
    }
    return ordered;
  }

  public static Map<String, Object> buildEvidenceFirstSchema() {
    Map<String, Object> bulletProps = new LinkedHashMap<>();
    bulletProps.put("summary", stringProp(5, 240));
    bulletProps.put("sourceQuote", stringProp(3, 240));

    Map<String, Object> bulletItem = new LinkedHashMap<>();
    bulletItem.put("type", "object");
    bulletItem.put("required", List.of("summary", "sourceQuote"));
    bulletItem.put("additionalProperties", false);
    bulletItem.put("properties", bulletProps);

    Map<String, Object> bulletsSchema = new LinkedHashMap<>();
    bulletsSchema.put("type", "array");
    bulletsSchema.put("minItems", 1);
    bulletsSchema.put("maxItems", 5);
    bulletsSchema.put("items", bulletItem);

    Map<String, Object> redFlagProps = new LinkedHashMap<>();
    redFlagProps.put("flag", stringProp(3, 160));
    redFlagProps.put("sourceQuote", stringProp(3, 240));

    Map<String, Object> redFlagItem = new LinkedHashMap<>();
    redFlagItem.put("type", "object");
    redFlagItem.put("required", List.of("flag", "sourceQuote"));
    redFlagItem.put("additionalProperties", false);
    redFlagItem.put("properties", redFlagProps);

    Map<String, Object> redFlagsSchema = new LinkedHashMap<>();
    redFlagsSchema.put("type", "array");
    redFlagsSchema.put("maxItems", 5);
    redFlagsSchema.put("items", redFlagItem);

    Map<String, Object> urgencySchema = new LinkedHashMap<>();
    urgencySchema.put("type", "string");
    urgencySchema.put("enum", List.of("ROUTINE", "URGENT"));

    // Insertion order matters: autoregressive models decide better when evidence precedes urgency.
    Map<String, Object> rootProps = new LinkedHashMap<>();
    rootProps.put("bullets", bulletsSchema);
    rootProps.put("redFlags", redFlagsSchema);
    rootProps.put("urgency", urgencySchema);

    Map<String, Object> root = new LinkedHashMap<>();
    root.put("type", "object");
    root.put("required", List.of("bullets", "redFlags", "urgency"));
    root.put("additionalProperties", false);
    root.put("properties", rootProps);
    return root;
  }

  public static Map<String, Object> buildChatRequest(String model, String noteText, int numThread) {
    return buildChatRequest(model, noteText, numThread, CONFIG.fewShot());
  }

  public static Map<String, Object> buildChatRequest(
      String model, String noteText, int numThread, boolean includeFewShot) {
    Map<String, Object> options = new LinkedHashMap<>();
    options.put("temperature", 0);
    options.put("num_thread", numThread);

    List<Map<String, Object>> messages = new ArrayList<>();
    Map<String, Object> systemMsg = new LinkedHashMap<>();
    systemMsg.put("role", "system");
    systemMsg.put("content", CONFIG.systemPrompt());
    messages.add(systemMsg);

    if (includeFewShot) {
      for (FewShotExample example : CONFIG.fewShotExamples()) {
        Map<String, Object> exUser = new LinkedHashMap<>();
        exUser.put("role", "user");
        exUser.put("content", "<clinical_note>\n" + example.noteText() + "\n</clinical_note>");
        messages.add(exUser);

        Map<String, Object> exAssistant = new LinkedHashMap<>();
        exAssistant.put("role", "assistant");
        exAssistant.put("content", toJson(example.response()));
        messages.add(exAssistant);
      }
    }

    Map<String, Object> userMsg = new LinkedHashMap<>();
    userMsg.put("role", "user");
    userMsg.put("content", "<clinical_note>\n" + noteText + "\n</clinical_note>");
    messages.add(userMsg);

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("model", model);
    payload.put("stream", false);
    payload.put("format", buildEvidenceFirstSchema());
    payload.put("options", options);
    payload.put("messages", messages);
    return payload;
  }

  private static String toJson(Object value) {
    try {
      return OBJECT_MAPPER.writeValueAsString(value);
    } catch (IOException ex) {
      throw new IllegalStateException("Failed to serialize few-shot example", ex);
    }
  }

  private static Map<String, Object> stringProp(int minLength, int maxLength) {
    Map<String, Object> prop = new LinkedHashMap<>();
    prop.put("type", "string");
    prop.put("minLength", minLength);
    prop.put("maxLength", maxLength);
    return prop;
  }
}
