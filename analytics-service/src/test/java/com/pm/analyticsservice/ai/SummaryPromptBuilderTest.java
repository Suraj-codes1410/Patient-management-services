package com.pm.analyticsservice.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SummaryPromptBuilderTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void formatSchemaPreservesEvidenceFirstKeyOrder() throws Exception {
    Map<String, Object> schema = SummaryPromptBuilder.buildEvidenceFirstSchema();
    String json = objectMapper.writeValueAsString(schema);
    JsonNode root = objectMapper.readTree(json);

    List<String> requiredOrder = new ArrayList<>();
    root.get("required").forEach(node -> requiredOrder.add(node.asText()));

    List<String> propertiesOrder = new ArrayList<>();
    root.get("properties").fieldNames().forEachRemaining(propertiesOrder::add);

    assertThat(requiredOrder).containsExactly("bullets", "redFlags", "urgency");
    assertThat(propertiesOrder).containsExactly("bullets", "redFlags", "urgency");
  }

  @Test
  void buildChatRequestIncludesModelOptionsAndOrderedFormat() throws Exception {
    Map<String, Object> request =
        SummaryPromptBuilder.buildChatRequest("llama3.2:3b", "58yo M chest pain.", 2, false);
    String json = objectMapper.writeValueAsString(request);
    JsonNode root = objectMapper.readTree(json);

    assertThat(root.get("model").asText()).isEqualTo("llama3.2:3b");
    assertThat(root.get("stream").asBoolean()).isFalse();
    assertThat(root.get("options").get("temperature").asInt()).isZero();
    assertThat(root.get("options").get("num_thread").asInt()).isEqualTo(2);

    List<String> formatPropOrder = new ArrayList<>();
    root.get("format").get("properties").fieldNames().forEachRemaining(formatPropOrder::add);
    assertThat(formatPropOrder).containsExactly("bullets", "redFlags", "urgency");

    assertThat(root.get("messages")).hasSize(2);
    assertThat(root.get("messages").get(0).get("role").asText()).isEqualTo("system");
    assertThat(root.get("messages").get(0).get("content").asText())
        .isEqualTo(SummaryPromptBuilder.getLoadedConfig().systemPrompt())
        .contains("FIRST bullet");
    assertThat(root.get("messages").get(1).get("content").asText())
        .contains("<clinical_note>")
        .contains("58yo M chest pain.")
        .contains("</clinical_note>");
  }

  @Test
  void defaultConfigEnablesFewShotWithOrderedExamples() throws Exception {
    assertThat(SummaryPromptBuilder.getLoadedConfig().fewShot()).isTrue();
    Map<String, Object> request =
        SummaryPromptBuilder.buildChatRequest("llama3.2:3b", "58yo M chest pain.", 2);
    String json = objectMapper.writeValueAsString(request);
    JsonNode root = objectMapper.readTree(json);

    assertThat(root.get("messages")).hasSize(6);
    JsonNode firstExample = objectMapper.readTree(root.get("messages").get(2).get("content").asText());
    List<String> order = new ArrayList<>();
    firstExample.fieldNames().forEachRemaining(order::add);
    assertThat(order).containsExactly("bullets", "redFlags", "urgency");
  }
}
