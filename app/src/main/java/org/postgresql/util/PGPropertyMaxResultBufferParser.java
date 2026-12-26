/*
 * Copyright (c) 2019, PostgreSQL Global Development Group (BSD-2-Clause).
 * Versión para Android: igual que la original, pero calcula la memoria disponible con
 * Runtime.maxMemory() porque java.lang.management no existe en Android.
 */
package org.postgresql.util;

public class PGPropertyMaxResultBufferParser {
  private static final String[] PERCENT_PHRASES = {"p", "pct", "percent"};

  private static long maxHeap() {
    return Runtime.getRuntime().maxMemory();
  }

  public static long parseProperty(String value) throws PSQLException {
    long result = -1;
    if (value != null) {
      if (percentLength(value) != -1) {
        result = (long) (Double.parseDouble(value.substring(0, value.length() - percentLength(value))) / 100.0 * maxHeap());
      } else if (!value.isEmpty()) {
        result = parseByteValue(value);
      }
    }
    if (result > 0.9 * maxHeap()) {
      result = (long) (0.9 * maxHeap());
    }
    return result;
  }

  private static int percentLength(String v) {
    int result = -1;
    for (String p : PERCENT_PHRASES) {
      if (v.length() > p.length() && v.endsWith(p)) {
        result = p.length();
      }
    }
    return result;
  }

  private static long parseByteValue(String value) throws PSQLException {
    char sign = value.charAt(value.length() - 1);
    String n = value.substring(0, value.length() - 1);
    switch (sign) {
      case '%':
        return -1L;
      case 'K': case 'k':
        return Integer.parseInt(n) * 1000L;
      case 'M': case 'm':
        return Integer.parseInt(n) * 1000L * 1000L;
      case 'G': case 'g':
        return Integer.parseInt(n) * 1000L * 1000L * 1000L;
      case 'T': case 't':
        return Integer.parseInt(n) * 1000L * 1000L * 1000L * 1000L;
      default:
        if (sign >= '0' && sign <= '9') {
          return Long.parseLong(value);
        }
        throw new PSQLException(GT.tr("Received MaxResultBuffer parameter can't be parsed. Value received to parse: {0}", value),
            PSQLState.SYNTAX_ERROR);
    }
  }
}
