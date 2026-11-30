package com.salmanmalvasi.studentcc.planning;

import android.content.Context;
import android.content.SharedPreferences;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import java.util.*;

/** Local scenario storage. This class has no attendance DAO or network dependency. */
public final class PlanRepository {
  public static final class Plan {
    @SerializedName("id")
    public String id;

    @SerializedName("label")
    public String label;

    @SerializedName("account")
    public String account;

    @SerializedName("semester")
    public String semester;

    @SerializedName("baseline")
    public String baseline;

    @SerializedName("from")
    public String from;

    @SerializedName("to")
    public String to;

    @SerializedName("componentKey")
    public String componentKey;

    @SerializedName("mode")
    public String mode;

    @SerializedName("savedAt")
    public long savedAt;

    @SerializedName("cancelled")
    public boolean cancelled;

    @SerializedName("sessionIds")
    public List<String> sessionIds = new ArrayList<>();
  }

  private final SharedPreferences prefs;
  private final Gson gson = new Gson();

  public PlanRepository(Context c) {
    this(c.getSharedPreferences("attendance_local_plans", Context.MODE_PRIVATE));
  }

  public PlanRepository(SharedPreferences prefs) {
    this.prefs = prefs;
  }

  public synchronized List<Plan> read(AcademicRepository.Scope scope) {
    try {
      Plan[] a = gson.fromJson(prefs.getString(scope.key(), "[]"), Plan[].class);
      List<Plan> r = new ArrayList<>();
      if (a != null)
        for (Plan p : a)
          if (p != null
              && scope.account.equals(p.account)
              && scope.semester.equals(p.semester)
              && p.id != null
              && p.from != null
              && p.to != null) {
            if (p.sessionIds == null) p.sessionIds = new ArrayList<>();
            r.add(p);
          }
      r.sort((a1, b) -> Long.compare(b.savedAt, a1.savedAt));
      return r;
    } catch (Exception e) {
      return new ArrayList<>();
    }
  }

  public synchronized Plan save(AcademicRepository.Scope scope, Plan p) {
    if (scope.account.isEmpty() || scope.semester.isEmpty())
      throw new IllegalStateException("Select an account and semester");
    if (p.id == null) p.id = UUID.randomUUID().toString();
    p.account = scope.account;
    p.semester = scope.semester;
    p.savedAt = System.currentTimeMillis();
    List<Plan> all = read(scope);
    all.removeIf(old -> old.id.equals(p.id));
    all.add(p);
    write(scope, all);
    return p;
  }

  public synchronized void cancel(AcademicRepository.Scope s, String id) {
    List<Plan> all = read(s);
    for (Plan p : all) if (p.id.equals(id)) p.cancelled = true;
    write(s, all);
  }

  public synchronized void delete(AcademicRepository.Scope s, String id) {
    List<Plan> all = read(s);
    all.removeIf(p -> p.id.equals(id));
    write(s, all);
  }

  private void write(AcademicRepository.Scope scope, List<Plan> plans) {
    if (!prefs.edit().putString(scope.key(), gson.toJson(plans)).commit())
      throw new IllegalStateException("Plan could not be saved");
  }
}
