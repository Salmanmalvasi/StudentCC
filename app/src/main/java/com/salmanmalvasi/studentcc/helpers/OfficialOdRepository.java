package com.salmanmalvasi.studentcc.helpers;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;
import com.salmanmalvasi.studentcc.integrations.studentcc.StudentCCSemesterResolver;
import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import com.salmanmalvasi.studentcc.sync.OfficialOdParser;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** One portal fetch path for authenticated login, routine sync and optional retries. */
public final class OfficialOdRepository {
    public static final String ENDPOINT = "searchStudentOdDetails";
    public static final long FRESHNESS_MS = TimeUnit.MINUTES.toMillis(5);
    private static volatile OfficialOdRepository instance;
    private final OfficialOdStore store;
    private final Supplier<Scope> scopeProvider;
    private final Supplier<Session> sessionProvider;
    private final PortalClient portal;
    private final LongSupplier clock;
    private final Map<String, Flight> inFlight = new HashMap<>();

    public interface PortalClient {
        String post(String endpoint, String data, String cookies, String userAgent) throws Exception;
    }
    public static final class Scope {
        public final String account, semester;
        public final boolean signedIn;
        public Scope(String account, String semester, boolean signedIn) {
            this.account = normalize(account); this.semester = clean(semester); this.signedIn = signedIn;
        }
    }
    public static final class Session {
        public final String account, semester, csrf, cookies, userAgent;
        public Session(String account, String semester, String csrf, String cookies, String userAgent) {
            this.account = normalize(account); this.semester = clean(semester);
            this.csrf = clean(csrf); this.cookies = clean(cookies); this.userAgent = userAgent;
        }
    }
    private static final class Flight { Single<OfficialOdSummary> request; }

    public static OfficialOdRepository getInstance(Context context) {
        if (instance == null) synchronized (OfficialOdRepository.class) {
            if (instance == null) instance = new OfficialOdRepository(context.getApplicationContext());
        }
        return instance;
    }

    public static void resetInstance() {
        synchronized (OfficialOdRepository.class) {
            if (instance != null) {
                synchronized (instance.inFlight) {
                    instance.inFlight.clear();
                }
                instance = null;
            }
        }
    }
    public OfficialOdRepository(Context context) {
        this(SettingsRepository.getSharedPreferences(context.getApplicationContext()),
                () -> activeScope(context.getApplicationContext()),
                () -> activeSession(context.getApplicationContext()), new OfficialOdPortalClient(), System::currentTimeMillis);
    }
    /** Dependency injection keeps the actual login/network/cache contract testable without a WebView. */
    public OfficialOdRepository(SharedPreferences preferences, Supplier<Scope> scopeProvider,
                                Supplier<Session> sessionProvider, PortalClient portal, LongSupplier clock) {
        this.store = new OfficialOdStore(preferences); this.scopeProvider = scopeProvider;
        this.sessionProvider = sessionProvider; this.portal = portal; this.clock = clock;
    }
    public OfficialOdSummary getCached() {
        Scope scope = scopeProvider.get(); return store.read(scope.account, scope.semester);
    }

    /** Home/sheet openings use the saved result; missing or stale data refreshes automatically. */
    public Single<OfficialOdSummary> refreshIfNeeded() {
        return Single.defer(() -> {
            OfficialOdSummary cached = getCached(); long now = clock.getAsLong();
            if (cached != null && now >= cached.fetchedAtMillis && now - cached.fetchedAtMillis < FRESHNESS_MS) {
                return Single.just(cached);
            }
            return refresh();
        });
    }
    public Single<OfficialOdSummary> refresh() {
        return Single.defer(() -> {
            if (!scopeProvider.get().signedIn) return Single.error(new IllegalStateException("Sign in to load OD details"));
            return fetch(sessionProvider.get());
        });
    }

    /** Used after native authentication, before the successful-login flag is published. */
    public Single<OfficialOdSummary> refreshForVerifiedSession() {
        return Single.defer(() -> fetch(sessionProvider.get()));
    }

    /** VTOP has already verified this account; the Home-screen signed-in flag can still be false. */
    public Single<OfficialOdSummary> refreshForAuthenticatedSession(String account, String semester,
            String csrf, String cookies, String userAgent) {
        return Single.defer(() -> fetch(new Session(account, semester, csrf, cookies, userAgent)));
    }

    private Single<OfficialOdSummary> fetch(Session session) {
        if (session == null || session.account.isEmpty() || session.semester.isEmpty()
                || session.csrf.isEmpty() || session.cookies.isEmpty()) {
            return Single.error(new IllegalStateException("A VTOP portal session is required to load OD details"));
        }
        if (!matches(session, scopeProvider.get())) return Single.error(new IllegalStateException("Selected account or semester changed"));
        // The proof is part of the in-memory key, so a new login never reuses an older session's request.
        String key = session.account + "\n" + session.semester + "\n" + session.csrf + "\n" + session.cookies;
        synchronized (inFlight) {
            Flight existing = inFlight.get(key); if (existing != null) return existing.request;
            Flight flight = new Flight();
            flight.request = Single.fromCallable(() -> {
                if (!matches(session, scopeProvider.get())) throw new IllegalStateException("Selected account or semester changed");
                String data = "_csrf=" + URLEncoder.encode(session.csrf, "UTF-8")
                        + "&authorizedID=" + URLEncoder.encode(session.account, "UTF-8")
                        + "&semesterSubId=" + URLEncoder.encode(session.semester, "UTF-8") + "&x=" + clock.getAsLong();
                String html = portal.post(ENDPOINT, data, session.cookies, session.userAgent);
                OfficialOdSummary summary = OfficialOdParser.parse(html, clock.getAsLong());
                Scope current = scopeProvider.get();
                if (!store.saveIfCurrent(session.account, session.semester, summary, current.account, current.semester)) {
                    throw new IllegalStateException("OD response belongs to an earlier account or semester");
                }
                return summary;
            }).subscribeOn(Schedulers.io()).doOnEvent((summary, error) -> {
                synchronized (inFlight) { if (inFlight.get(key) == flight) inFlight.remove(key); }
            }).cache();
            inFlight.put(key, flight); return flight.request;
        }
    }
    private static boolean matches(Session session, Scope scope) {
        return session.account.equals(scope.account) && session.semester.equals(scope.semester);
    }
    private static Scope activeScope(Context context) {
        SharedPreferences settings = SettingsRepository.getSharedPreferences(context);
        String account = SettingsRepository.getAuthorizedUsername(context);
        String selected = settings.getString("semester", "");
        String semester = StudentCCSemesterResolver.resolve(selected, settings.getString("semestersMapJson", ""),
                settings.getString("semesterID", settings.getString("semesterSubId", "")));
        if (semester.isEmpty() && (selected == null || selected.trim().isEmpty())
                && account.equals(settings.getString("last_vtop_semester_owner", ""))) {
            semester = settings.getString("last_vtop_semester_id", "");
        }
        return new Scope(account, semester, SettingsRepository.isSignedIn(context));
    }
    private static Session activeSession(Context context) {
        Scope scope = activeScope(context); SharedPreferences settings = SettingsRepository.getSharedPreferences(context);
        return new Session(scope.account, scope.semester, settings.getString("last_csrf", ""),
                CookieManager.getInstance().getCookie(SettingsRepository.VTOP_BASE_URL),
                settings.getString("authorisedUserAgent", settings.getString("userAgent", null)));
    }
    private static String clean(String value) { return value == null ? "" : value.trim(); }
    private static String normalize(String value) { return clean(value).toUpperCase(Locale.US); }
}
