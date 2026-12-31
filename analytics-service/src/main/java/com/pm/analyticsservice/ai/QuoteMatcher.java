package com.pm.analyticsservice.ai;

import java.util.Locale;

/**
 * Checks whether a model-supplied quote appears verbatim (whitespace/case-normalized)
 * inside the source clinical note. Proves presence only — never semantic entailment.
 */
public final class QuoteMatcher {

  private QuoteMatcher() {
  }

  public static boolean isQuoteFound(String noteText, String sourceQuote) {
    if (noteText == null || sourceQuote == null || sourceQuote.isBlank()) {
      return false;
    }
    return normalize(noteText).contains(normalize(sourceQuote));
  }

  private static String normalize(String value) {
    return value.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
  }
}
