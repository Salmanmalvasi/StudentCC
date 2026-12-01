package com.salmanmalvasi.studentcc.integrations.studentcc;

import com.salmanmalvasi.studentcc.helpers.OfficialOdPortalClient;
import com.salmanmalvasi.studentcc.helpers.OfficialOdRepository;
import com.salmanmalvasi.studentcc.models.OfficialOdSummary;
import com.salmanmalvasi.studentcc.sync.OfficialOdParserTest;
import io.reactivex.rxjava3.observers.TestObserver;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import okio.GzipSink;
import okio.Okio;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Tests the real HTTP/parser/store path for login-before-Home and automatic reopening. */
public class OfficialOdAutoSyncTest {
    private MockWebServer server;
    private StudentCCSharingStoreTest.TestPreferences preferences;
    private AtomicReference<OfficialOdRepository.Scope> scope;
    private AtomicLong now;
    private OfficialOdRepository repository;

    @Before public void setup() throws Exception {
        server = new MockWebServer(); server.start();
        preferences = new StudentCCSharingStoreTest.TestPreferences();
        scope = new AtomicReference<>(new OfficialOdRepository.Scope("ACCOUNT_A", "CH20262701", false));
        now = new AtomicLong(1_800_000_000_000L);
        repository = newRepository();
    }
    private OfficialOdRepository newRepository() {
        return new OfficialOdRepository(preferences, scope::get,
                () -> new OfficialOdRepository.Session(scope.get().account, scope.get().semester,
                        "test-csrf", "JSESSIONID=test-session", "test-user-agent"),
                new OfficialOdPortalClient(server.url("/").toString(), new OkHttpClient()), now::get);
    }
    @After public void teardown() throws Exception { server.shutdown(); }
    private String page(int count) { return OfficialOdParserTest.PAGE.replace("Total Count : 39", "Total Count : " + count); }
    private OfficialOdSummary loginFetch() {
        return repository.refreshForAuthenticatedSession("account_a", "CH20262701", "test-csrf",
                "JSESSIONID=test-session", "test-user-agent").blockingGet();
    }

    @Test public void loginFetchesAndPersistsBeforeTheSignedInFlagIsSet() throws Exception {
        server.enqueue(new MockResponse().setBody(page(17)));
        assertFalse(scope.get().signedIn);
        assertEquals(17, loginFetch().totalCount);
        assertEquals(17, newRepository().getCached().totalCount);
        assertEquals("Workshop", newRepository().getCached().entries.get(0).reason);
        RecordedRequest request = server.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("POST", request.getMethod()); assertEquals("/searchStudentOdDetails", request.getPath());
        assertEquals("JSESSIONID=test-session", request.getHeader("Cookie"));
        assertEquals("test-user-agent", request.getHeader("User-Agent"));
        String body = request.getBody().readUtf8();
        assertTrue(body.contains("authorizedID=ACCOUNT_A")); assertTrue(body.contains("semesterSubId=CH20262701"));
        assertTrue(body.contains("_csrf=test-csrf")); assertFalse(body.contains("password"));
    }
    @Test public void nativeLoginCanFetchBeforePublishingItsSuccessFlag() {
        server.enqueue(new MockResponse().setBody(page(6)));
        assertEquals(6, repository.refreshForVerifiedSession().blockingGet().totalCount);
        assertFalse(scope.get().signedIn);
        assertEquals(6, repository.getCached().totalCount);
    }
    @Test public void cachedHomeAndSheetOpeningsDoNotRequestAnotherRefresh() {
        server.enqueue(new MockResponse().setBody(page(17))); loginFetch();
        scope.set(new OfficialOdRepository.Scope("ACCOUNT_A", "CH20262701", true));
        assertEquals(17, repository.refreshIfNeeded().blockingGet().totalCount);
        assertEquals(17, repository.refreshIfNeeded().blockingGet().totalCount);
        assertEquals(1, server.getRequestCount());
    }
    @Test public void missingOrStaleDataLoadsAutomaticallyAndUsesTheNewServerCount() {
        scope.set(new OfficialOdRepository.Scope("ACCOUNT_A", "CH20262701", true));
        server.enqueue(new MockResponse().setBody(page(6)));
        assertEquals(6, repository.refreshIfNeeded().blockingGet().totalCount);
        now.addAndGet(OfficialOdRepository.FRESHNESS_MS + 1);
        server.enqueue(new MockResponse().setBody(page(23)));
        assertEquals(23, repository.refreshIfNeeded().blockingGet().totalCount);
        assertEquals(23, newRepository().getCached().totalCount);
        assertEquals(2, server.getRequestCount());
    }
    @Test public void homeAndSheetShareTheSamePendingRequest() throws Exception {
        scope.set(new OfficialOdRepository.Scope("ACCOUNT_A", "CH20262701", true));
        server.enqueue(new MockResponse().setBody(page(11)).setBodyDelay(200, TimeUnit.MILLISECONDS));
        TestObserver<OfficialOdSummary> home = repository.refreshIfNeeded().test();
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
        TestObserver<OfficialOdSummary> sheet = repository.refreshIfNeeded().test();
        home.awaitDone(2, TimeUnit.SECONDS).assertValue(value -> value.totalCount == 11);
        sheet.awaitDone(2, TimeUnit.SECONDS).assertValue(value -> value.totalCount == 11);
        assertEquals(1, server.getRequestCount());
    }
    @Test public void compressedPortalHtmlIsDecodedBeforeParsing() throws Exception {
        Buffer compressed = new Buffer();
        okio.BufferedSink sink = Okio.buffer(new GzipSink(compressed)); sink.writeUtf8(page(8)); sink.close();
        server.enqueue(new MockResponse().setHeader("Content-Encoding", "gzip")
                .setHeader("Content-Type", "text/html").setBody(compressed));
        assertEquals(8, loginFetch().totalCount);
        assertEquals("gzip", server.takeRequest().getHeader("Accept-Encoding"));
    }
    @Test public void expiredSessionKeepsTheSavedCountAndReasons() {
        server.enqueue(new MockResponse().setBody(page(17))); loginFetch();
        server.enqueue(new MockResponse().setResponseCode(403));
        repository.refreshForVerifiedSession().test().awaitDone(2, TimeUnit.SECONDS).assertError(Throwable.class);
        assertEquals(17, repository.getCached().totalCount);
        assertEquals("Example & workshop", repository.getCached().entries.get(0).remarks);
    }
    @Test public void aLateEarlierSemesterResponseDoesNotReplaceTheActiveOne() throws Exception {
        server.enqueue(new MockResponse().setBody(page(9)).setBodyDelay(200, TimeUnit.MILLISECONDS));
        TestObserver<OfficialOdSummary> old = repository.refreshForVerifiedSession().test();
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
        scope.set(new OfficialOdRepository.Scope("ACCOUNT_A", "CH20262705", true));
        old.awaitDone(2, TimeUnit.SECONDS).assertError(IllegalStateException.class);
        assertNull(repository.getCached());
    }
}
