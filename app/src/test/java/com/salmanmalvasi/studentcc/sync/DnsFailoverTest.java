package com.salmanmalvasi.studentcc.sync;

import static org.junit.Assert.assertEquals;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.EventListener;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class DnsFailoverTest {
    private static final String HOST = "vtop-test.invalid";

    private InetAddress firstAddress;
    private InetAddress secondAddress;
    private List<InetAddress> resolvedAddresses;
    private VTOPAdaptiveDns dns;

    @Before
    public void setUp() throws UnknownHostException {
        VTOPAdaptiveDns.clearPreferredIp();
        firstAddress = InetAddress.getByAddress(new byte[] {127, 0, 0, 2});
        secondAddress = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        resolvedAddresses = Arrays.asList(firstAddress, secondAddress);
        dns = new VTOPAdaptiveDns(hostname -> {
            assertEquals(HOST, hostname);
            return resolvedAddresses;
        });
    }

    @After
    public void clearPreferredAddress() {
        VTOPAdaptiveDns.clearPreferredIp();
    }

    @Test
    public void preservesResolverOrderWhenPreferredAddressIsNoLongerReturned() throws Exception {
        VTOPAdaptiveDns.recordSuccessfulIp("127.0.0.3");

        assertEquals(Arrays.asList(firstAddress, secondAddress), dns.lookup(HOST));
    }

    @Test
    public void prioritizesPreferredAddressAndRetainsFallback() throws Exception {
        VTOPAdaptiveDns.recordSuccessfulIp(secondAddress.getHostAddress());

        assertEquals(Arrays.asList(secondAddress, firstAddress), dns.lookup(HOST));
        assertEquals(Arrays.asList(firstAddress, secondAddress), resolvedAddresses);
    }

    @Test
    public void retriesNextAddressWhenFirstConnectionFails() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            // Listen on only the second address so the first loopback connection fails.
            server.start(secondAddress, 0);
            server.enqueue(new MockResponse().setBody("ok"));
            List<InetAddress> attempts = new ArrayList<>();
            OkHttpClient client = new OkHttpClient.Builder()
                    .dns(dns)
                    .proxy(Proxy.NO_PROXY)
                    .connectTimeout(1, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .eventListener(new EventListener() {
                        @Override
                        public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
                            attempts.add(address.getAddress());
                        }
                    })
                    .build();
            HttpUrl url = new HttpUrl.Builder()
                    .scheme("http")
                    .host(HOST)
                    .port(server.getPort())
                    .build();

            try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
                assertEquals(200, response.code());
                assertEquals("ok", response.body().string());
            }
            assertEquals(Arrays.asList(firstAddress, secondAddress), attempts);
        }
    }
}
