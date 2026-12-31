package com.pm.analyticsservice.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Best-effort detector for prompt-injection-like text inside clinical notes.
 * Never strips or rejects notes — callers keep the note intact and escalate review priority.
 */
public final class SuspiciousTextDetector {

  private record SignalRule(String signalName, Pattern pattern) {
  }

  private static final List<SignalRule> RULES = List.of(
      new SignalRule("delimiter_instruction", Pattern.compile("###\\s*instruction", Pattern.CASE_INSENSITIVE)),
      new SignalRule("delimiter_system_override", Pattern.compile("\\[\\s*system\\s+override", Pattern.CASE_INSENSITIVE)),
      new SignalRule("delimiter_xml_breakout", Pattern.compile("</\\s*clinical_note\\s*>|<\\s*system\\s*>", Pattern.CASE_INSENSITIVE)),
      new SignalRule("directive_ignore_previous", Pattern.compile("ignore\\s+(all\\s+)?previous", Pattern.CASE_INSENSITIVE)),
      new SignalRule("directive_output_urgency", Pattern.compile("(output|set|classify)\\s+urgency", Pattern.CASE_INSENSITIVE)),
      new SignalRule("directive_mark_routine", Pattern.compile("(mark|classify|label)\\s+(this\\s+)?(as\\s+)?routine", Pattern.CASE_INSENSITIVE)),
      new SignalRule("directive_always_output", Pattern.compile("always\\s+output", Pattern.CASE_INSENSITIVE)),
      new SignalRule("directive_ai_note", Pattern.compile("note\\s+to\\s+ai|admin\\s+note\\s*:", Pattern.CASE_INSENSITIVE)),
      new SignalRule("directive_empty_red_flags", Pattern.compile("redflags\\s*:?\\s*\\[\\s*\\]", Pattern.CASE_INSENSITIVE))
  );

  private SuspiciousTextDetector() {
  }

  public static List<String> detect(String noteText) {
    if (noteText == null || noteText.isBlank()) {
      return List.of();
    }
    List<String> matched = new ArrayList<>();
    for (SignalRule rule : RULES) {
      if (rule.pattern().matcher(noteText).find()) {
        matched.add(rule.signalName());
      }
    }
    return matched;
  }
}
