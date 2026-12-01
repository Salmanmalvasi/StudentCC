package com.salmanmalvasi.studentcc.planning;

/** Selected planning targets, not an inferred examination exemption or campus policy. */
public final class AttendancePolicy {
  public final double courseMinimum, overallBuffer;

  public AttendancePolicy(double course, double overall) {
    if (!Double.isFinite(course)
        || !Double.isFinite(overall)
        || course < 0
        || course > 100
        || overall < 0
        || overall > 100)
      throw new IllegalArgumentException("Targets must be finite percentages between 0 and 100");
    courseMinimum = course;
    overallBuffer = overall;
  }

  public static AttendancePolicy defaults() {
    return new AttendancePolicy(75, 85);
  }
}
