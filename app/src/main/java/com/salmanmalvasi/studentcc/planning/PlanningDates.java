package com.salmanmalvasi.studentcc.planning;

import java.time.*;

/**
 * Material date-picker values encode calendar dates at UTC midnight, independently of device zone.
 */
public final class PlanningDates {
  public static long pickerDay(LocalDate date) {
    return date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
  }

  public static LocalDate selectedDate(long timestamp) {
    return Instant.ofEpochMilli(timestamp).atZone(ZoneOffset.UTC).toLocalDate();
  }
}
