package com.pm.analyticsservice.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Strict Java mirror of eval/benchmark.py validate_summary_payload().
 * Rejects extra keys, wrong types, out-of-range lengths, and cross-field urgency mismatches.
 */
public final class SummaryPayloadValidator {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
  private static final Set<String> ROOT_KEYS = Set.of("urgency", "bullets", "redFlags");
  private static final Set<String> BULLET_KEYS = Set.of("summary", "sourceQuote");
  private static final Set<String> RED_FLAG_KEYS = Set.of("flag", "sourceQuote");

  private SummaryPayloadValidator() {
  }

  public record BulletItem(String summary, String sourceQuote) {
  }

  public record RedFlagItem(String flag, String sourceQuote) {
  }

  public record SummaryPayload(
      List<BulletItem> bullets,
      List<RedFlagItem> redFlags,
      String urgency) {
  }

  public record ValidationResult(
      boolean valid,
      List<String> errors,
      SummaryPayload payload) {
  }

  public static ValidationResult validateJson(String rawJson) {
    if (rawJson == null || rawJson.isBlank()) {
      return new ValidationResult(false, List.of("Empty JSON response"), null);
    }
    final JsonNode root;
    try {
      root = OBJECT_MAPPER.readTree(rawJson);
    } catch (JsonProcessingException ex) {
      return new ValidationResult(false, List.of("invalid JSON: " + ex.getOriginalMessage()), null);
    }
    return validateNode(root);
  }

  public static ValidationResult validateNode(JsonNode root) {
    List<String> errors = new ArrayList<>();
    if (root == null || !root.isObject()) {
      return new ValidationResult(false, List.of("Root JSON value must be an object"), null);
    }

    Set<String> actualKeys = fieldNames(root);
    Set<String> missingRoot = new TreeSet<>(ROOT_KEYS);
    missingRoot.removeAll(actualKeys);
    Set<String> extraRoot = new TreeSet<>(actualKeys);
    extraRoot.removeAll(ROOT_KEYS);
    if (!missingRoot.isEmpty()) {
      errors.add("Missing root keys: " + missingRoot);
    }
    if (!extraRoot.isEmpty()) {
      errors.add("Unexpected root keys: " + extraRoot);
    }

    JsonNode urgencyNode = root.get("urgency");
    String urgency = (urgencyNode != null && urgencyNode.isTextual()) ? urgencyNode.asText() : null;
    if (!"ROUTINE".equals(urgency) && !"URGENT".equals(urgency)) {
      errors.add("urgency must be ROUTINE or URGENT");
    }

    List<BulletItem> bullets = new ArrayList<>();
    JsonNode bulletsNode = root.get("bullets");
    if (bulletsNode == null || !bulletsNode.isArray()
        || bulletsNode.isEmpty() || bulletsNode.size() > 5) {
      errors.add("bullets must be an array with 1 to 5 items");
    } else {
      for (int i = 0; i < bulletsNode.size(); i++) {
        JsonNode item = bulletsNode.get(i);
        if (!item.isObject()) {
          errors.add("bullets[" + i + "] must be an object");
          continue;
        }
        Set<String> extra = new TreeSet<>(fieldNames(item));
        extra.removeAll(BULLET_KEYS);
        if (!extra.isEmpty()) {
          errors.add("bullets[" + i + "] has unexpected keys: " + extra);
        }
        String summary = validateStringField(item, "summary", 5, 240, "bullets[" + i + "]", errors);
        String quote = validateStringField(item, "sourceQuote", 3, 240, "bullets[" + i + "]", errors);
        if (summary != null && quote != null) {
          bullets.add(new BulletItem(summary, quote));
        }
      }
    }

    List<RedFlagItem> redFlags = new ArrayList<>();
    JsonNode redFlagsNode = root.get("redFlags");
    if (redFlagsNode == null || !redFlagsNode.isArray() || redFlagsNode.size() > 5) {
      errors.add("redFlags must be an array with 0 to 5 items");
    } else {
      for (int i = 0; i < redFlagsNode.size(); i++) {
        JsonNode item = redFlagsNode.get(i);
        if (!item.isObject()) {
          errors.add("redFlags[" + i + "] must be an object");
          continue;
        }
        Set<String> extra = new TreeSet<>(fieldNames(item));
        extra.removeAll(RED_FLAG_KEYS);
        if (!extra.isEmpty()) {
          errors.add("redFlags[" + i + "] has unexpected keys: " + extra);
        }
        String flag = validateStringField(item, "flag", 3, 160, "redFlags[" + i + "]", errors);
        String quote = validateStringField(item, "sourceQuote", 3, 240, "redFlags[" + i + "]", errors);
        if (flag != null && quote != null) {
          redFlags.add(new RedFlagItem(flag, quote));
        }
      }

      if ("ROUTINE".equals(urgency) && !redFlagsNode.isEmpty()) {
        errors.add("ROUTINE summaries must have empty redFlags");
      }
      if ("URGENT".equals(urgency) && redFlagsNode.isEmpty()) {
        errors.add("URGENT summaries must have at least one item in redFlags");
      }
    }

    if (!errors.isEmpty()) {
      return new ValidationResult(false, errors, null);
    }
    return new ValidationResult(true, List.of(), new SummaryPayload(bullets, redFlags, urgency));
  }

  private static String validateStringField(
      JsonNode obj, String key, int minLen, int maxLen, String prefix, List<String> errors) {
    JsonNode valueNode = obj.get(key);
    if (valueNode == null || !valueNode.isTextual()) {
      errors.add(prefix + "." + key + " must be a string");
      return null;
    }
    String value = valueNode.asText();
    int len = value.strip().length();
    if (len < minLen || len > maxLen) {
      errors.add(prefix + "." + key + " length must be between " + minLen + " and " + maxLen);
      return null;
    }
    return value;
  }

  private static Set<String> fieldNames(JsonNode objectNode) {
    Set<String> names = new TreeSet<>();
    Iterator<String> it = objectNode.fieldNames();
    while (it.hasNext()) {
      names.add(it.next());
    }
    return names;
  }
}
