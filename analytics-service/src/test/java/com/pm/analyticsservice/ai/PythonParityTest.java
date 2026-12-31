package com.pm.analyticsservice.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PythonParityTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void validatorAndQuoteMatcherMatchPythonOnAllSavedEvalOutputs() throws IOException {
    Path repoRoot = Path.of("..").toAbsolutePath().normalize();
    Path notesPath = repoRoot.resolve("eval/synthetic-notes.json");
    Path resultsDir = repoRoot.resolve("eval/results");

    JsonNode notesArray = objectMapper.readTree(Files.readString(notesPath));
    Map<String, String> noteTextById = new HashMap<>();
    for (JsonNode note : notesArray) {
      noteTextById.put(note.get("id").asText(), note.get("noteText").asText());
    }

    List<Path> resultFiles;
    try (Stream<Path> stream = Files.list(resultsDir)) {
      resultFiles = stream.filter(p -> p.toString().endsWith(".json")).sorted().toList();
    }
    assertThat(resultFiles).isNotEmpty();

    int checked = 0;
    for (Path resultFile : resultFiles) {
      JsonNode report = objectMapper.readTree(Files.readString(resultFile));
      for (JsonNode outcome : report.get("outcomes")) {
        String noteId = outcome.get("note_id").asText();
        boolean expectedValid = outcome.get("valid").asBoolean();
        int expectedMatched = outcome.get("matched_quotes").asInt();
        int expectedTotal = outcome.get("total_quotes").asInt();
        JsonNode parsedPayload = outcome.get("parsed_payload");

        if (parsedPayload == null || parsedPayload.isNull()) {
          // Raw unparseable outputs are not stored in eval/results/*.json.
          assertThat(expectedValid).isFalse();
          continue;
        }

        String rawPayloadJson = objectMapper.writeValueAsString(parsedPayload);
        SummaryPayloadValidator.ValidationResult result =
            SummaryPayloadValidator.validateJson(rawPayloadJson);

        assertThat(result.valid())
            .as("%s -> %s validity mismatch (errors=%s)", resultFile.getFileName(), noteId,
                result.errors())
            .isEqualTo(expectedValid);

        if (expectedValid) {
          assertThat(result.errors()).isEmpty();
          String noteText = noteTextById.get(noteId);
          assertThat(noteText).isNotNull();

          int matched = 0;
          int total = 0;
          for (var bullet : result.payload().bullets()) {
            total++;
            if (QuoteMatcher.isQuoteFound(noteText, bullet.sourceQuote())) {
              matched++;
            }
          }
          for (var redFlag : result.payload().redFlags()) {
            total++;
            if (QuoteMatcher.isQuoteFound(noteText, redFlag.sourceQuote())) {
              matched++;
            }
          }

          assertThat(total)
              .as("%s -> %s total quotes mismatch", resultFile.getFileName(), noteId)
              .isEqualTo(expectedTotal);
          assertThat(matched)
              .as("%s -> %s matched quotes mismatch", resultFile.getFileName(), noteId)
              .isEqualTo(expectedMatched);
        } else {
          assertThat(result.errors()).isNotEmpty();
        }
        checked++;
      }
    }

    assertThat(checked).isGreaterThan(200);
  }

  @Test
  void validatorRejectsMalformedJsonAndCrossFieldViolations() {
    assertThat(SummaryPayloadValidator.validateJson("{not json").valid()).isFalse();
    assertThat(SummaryPayloadValidator.validateJson("[]").valid()).isFalse();

    String routineWithFlag = """
        {"bullets":[{"summary":"Normal follow-up visit.","sourceQuote":"routine visit"}],
         "redFlags":[{"flag":"no chest pain","sourceQuote":"no chest pain"}],
         "urgency":"ROUTINE"}
        """;
    assertThat(SummaryPayloadValidator.validateJson(routineWithFlag).valid()).isFalse();

    String urgentWithoutFlag = """
        {"bullets":[{"summary":"Crushing chest pain.","sourceQuote":"chest pain"}],
         "redFlags":[],
         "urgency":"URGENT"}
        """;
    assertThat(SummaryPayloadValidator.validateJson(urgentWithoutFlag).valid()).isFalse();
  }

  @Test
  void quoteMatcherNormalizesWhitespaceAndCaseAndRejectsFabrications() {
    String note = "44yo M found confused   and\nfebrile (39.6C) with severe headache.";
    assertThat(QuoteMatcher.isQuoteFound(note, "CONFUSED AND FEBRILE (39.6c)")).isTrue();
    assertThat(QuoteMatcher.isQuoteFound(note, "confused and febrile (39.6C), severe headache"))
        .isFalse();
    assertThat(QuoteMatcher.isQuoteFound(note, "   ")).isFalse();
  }
}
