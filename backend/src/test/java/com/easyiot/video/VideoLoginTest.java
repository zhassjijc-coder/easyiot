package com.easyiot.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.MGF1ParameterSpec;
import java.util.Base64;
import java.util.concurrent.atomic.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import static org.assertj.core.api.Assertions.*;

class VideoLoginTest {
    @Test void stableReleaseRsaLoginIsEncryptedCachedAndRefreshedOnceOn401() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); var pair = generator.generateKeyPair();
        String pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----";
        var json = new ObjectMapper(); var logins = new AtomicInteger(); var rejected = new AtomicBoolean();
        var credentials = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body; int status = 200;
            try {
                if (exchange.getRequestURI().getPath().equals("/login/key")) body = "{\"key\":\"" + Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.UTF_8)) + "\"}";
                else if (exchange.getRequestURI().getPath().equals("/login")) {
                    var encrypted = json.readTree(exchange.getRequestBody()).path("data").asText();
                    var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
                    cipher.init(Cipher.DECRYPT_MODE, pair.getPrivate(), new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
                    credentials.set(new String(cipher.doFinal(Base64.getDecoder().decode(encrypted)), StandardCharsets.UTF_8));
                    body = "{\"token\":\"token_" + logins.incrementAndGet() + "\"}";
                } else {
                    if (rejected.getAndSet(false)) status = 401;
                    body = "{\"items\":[],\"total\":0}";
                }
            } catch (Exception e) { status = 500; body = "{}"; }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            var config = new VideoProperties(); config.setEnabled(true); config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            config.setUsername("iot_account"); config.setPassword("test_password");
            var client = new VideoClient(config, json);
            client.channels(1, 10, ""); client.channels(2, 10, "");
            assertThat(logins.get()).isEqualTo(1);
            assertThat(json.readTree(credentials.get()).path("password").asText()).isEqualTo("test_password");
            rejected.set(true); client.channels(1, 10, "");
            assertThat(logins.get()).isEqualTo(2);
        } finally { server.stop(0); }
    }
}
