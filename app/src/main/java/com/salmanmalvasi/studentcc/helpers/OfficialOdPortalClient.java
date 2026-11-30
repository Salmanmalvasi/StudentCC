package com.salmanmalvasi.studentcc.helpers;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Normal portal form POST; OkHttp owns Accept-Encoding and transparently decodes gzip. */
public final class OfficialOdPortalClient implements OfficialOdRepository.PortalClient {
    private static final OkHttpClient DEFAULT_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true).build();
    private final String baseUrl;
    private final OkHttpClient client;
    public OfficialOdPortalClient() {
        this(SettingsRepository.VTOP_BASE_URL + "/", DEFAULT_CLIENT);
    }
    public OfficialOdPortalClient(String baseUrl, OkHttpClient client) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/"; this.client = client;
    }
    @Override public String post(String endpoint, String data, String cookies, String userAgent) throws IOException {
        Request request = new Request.Builder().url(baseUrl + endpoint)
                .post(RequestBody.create(MediaType.parse("application/x-www-form-urlencoded; charset=UTF-8"), data))
                .header("Cookie", cookies).header("User-Agent", userAgent == null || userAgent.isEmpty()
                        ? FastScraper.DEFAULT_USER_AGENT : userAgent)
                .header("Referer", baseUrl + "content").header("X-Requested-With", "XMLHttpRequest")
                .header("Origin", HttpUrl.parse(baseUrl).resolve("/").toString().replaceAll("/$", ""))
                .header("Accept", "text/html, */*").build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IOException("OD request failed (HTTP " + response.code() + ")");
            return response.body().string();
        }
    }
}
