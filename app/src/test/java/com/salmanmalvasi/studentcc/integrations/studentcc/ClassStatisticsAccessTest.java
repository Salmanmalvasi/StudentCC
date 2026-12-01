package com.salmanmalvasi.studentcc.integrations.studentcc;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.subjects.SingleSubject;
import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class ClassStatisticsAccessTest {
    @Test public void statisticsRequireAuthenticatedAccountAndCurrentSharingConsent() {
        assertTrue(ClassStatisticsAccess.isEnabled(true, "ACCOUNT_A", true, false, false));
        assertFalse(ClassStatisticsAccess.isEnabled(false, "ACCOUNT_A", true, false, false));
        assertFalse(ClassStatisticsAccess.isEnabled(true, "", true, false, false));
        assertFalse(ClassStatisticsAccess.isEnabled(true, "ACCOUNT_A", false, false, false));
        assertFalse(ClassStatisticsAccess.isEnabled(true, "ACCOUNT_A", true, true, false));
        assertFalse(ClassStatisticsAccess.isEnabled(true, "ACCOUNT_A", true, false, true));
    }
    @Test public void optOutDoesNotReadCacheOrStartNetworkRequest() {
        AtomicInteger fetches = new AtomicInteger();
        assertEquals("locked", ClassStatisticsAccess.guard(() -> "", () -> {
            fetches.incrementAndGet(); return Single.just("cached average");
        }, () -> "locked").blockingGet());
        assertEquals(0, fetches.get());
    }
    @Test public void accountAndConsentAreCheckedAtSubscriptionAndDelivery() {
        AtomicReference<String> account = new AtomicReference<>("ACCOUNT_A");
        SingleSubject<String> network = SingleSubject.create();
        io.reactivex.rxjava3.observers.TestObserver<String> observer = ClassStatisticsAccess.guard(account::get,
                () -> network, () -> "locked").test();
        account.set("ACCOUNT_B"); network.onSuccess("average for A");
        observer.assertValue("locked");
        account.set("ACCOUNT_A");
        Single<String> deferred = ClassStatisticsAccess.guard(account::get, () -> Single.just("average"), () -> "locked");
        account.set(""); deferred.test().assertValue("locked");
    }
    @Test public void refreshedSessionWithSameAccountKeepsAccess() {
        AtomicReference<String> account = new AtomicReference<>("ACCOUNT_A");
        SingleSubject<String> network = SingleSubject.create();
        io.reactivex.rxjava3.observers.TestObserver<String> observer = ClassStatisticsAccess.guard(account::get,
                () -> network, () -> "locked").test();
        account.set("ACCOUNT_A"); network.onSuccess("average");
        observer.assertValue("average");
    }
}
