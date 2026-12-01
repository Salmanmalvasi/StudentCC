package com.salmanmalvasi.studentcc.integrations.studentcc;

import java.util.function.Supplier;
import io.reactivex.rxjava3.core.Single;

/** Applies the sharing requirement before a fetch/cache read and again before delivery. */
public final class ClassStatisticsAccess {
    private ClassStatisticsAccess() {}

    public static boolean isEnabled(boolean signedIn, String username, boolean sharing,
                                    boolean removalPending, boolean consentPending) {
        return signedIn && username != null && !username.trim().isEmpty()
                && sharing && !removalPending && !consentPending;
    }

    public static <T> Single<T> guard(Supplier<String> account, Supplier<Single<T>> fetch,
                                     Supplier<T> unavailable) {
        return Single.defer(() -> {
            String granted = account.get();
            if (granted == null || granted.isEmpty()) return Single.just(unavailable.get());
            return fetch.get().map(result -> granted.equals(account.get()) ? result : unavailable.get());
        });
    }
}
