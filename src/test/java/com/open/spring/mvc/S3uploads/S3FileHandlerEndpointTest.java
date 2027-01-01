package com.open.spring.mvc.S3uploads;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.services.s3.S3Client;

/**
 * Where S3FileHandler sends files, using the real application.properties and the names people put
 * in .env. Nothing here reaches AWS: the local server is a small one inside the test.
 */
class S3FileHandlerEndpointTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> {
                try {
                    context.getEnvironment().getPropertySources()
                            .addLast(new ResourcePropertySource("classpath:application.properties"));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            })
            .withUserConfiguration(S3FileHandler.class)
            .withPropertyValues("AWS_BUCKET_NAME=my-bucket", "AWS_REGION=us-east-2",
                    "AWS_ACCESS_KEY_ID=local-access-key", "AWS_SECRET_ACCESS_KEY=local-secret-key-change-me",
                    "AWS_S3_ENDPOINT=", "AWS_S3_PATH_STYLE_ACCESS=");

    /** The address the handler's client would use for a file. Works it out without connecting. */
    private static String addressOf(S3FileHandler handler) {
        S3Client client = (S3Client) ReflectionTestUtils.getField(handler, "s3Client");
        return client.utilities().getUrl(url -> url.bucket("my-bucket").key("CSA/notes.txt")).toString();
    }

    @Test
    void withNoEndpointFilesGoToAws() {
        runner.run(context -> assertEquals("https://my-bucket.s3.us-east-2.amazonaws.com/CSA/notes.txt",
                addressOf(context.getBean(S3FileHandler.class))));
    }

    @Test
    void theBucketGoesInThePathForAnEndpointUnlessTheSettingSaysOtherwise() {
        ApplicationContextRunner local = runner.withPropertyValues("AWS_S3_ENDPOINT=http://localhost:9000");

        local.run(context -> assertEquals("http://localhost:9000/my-bucket/CSA/notes.txt",
                addressOf(context.getBean(S3FileHandler.class))));
        local.withPropertyValues("AWS_S3_PATH_STYLE_ACCESS=false")
                .run(context -> assertEquals("http://my-bucket.localhost:9000/CSA/notes.txt",
                        addressOf(context.getBean(S3FileHandler.class))));
    }

    @Test
    void withAnEndpointAnUploadGoesToThatServer() throws IOException {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            runner.withPropertyValues("AWS_S3_ENDPOINT=http://127.0.0.1:" + server.getAddress().getPort())
                    .run(context -> assertEquals("notes.txt",
                            context.getBean(S3FileHandler.class).uploadFile("aGVsbG8=", "notes.txt", "CSA")));
        } finally {
            server.stop(0);
        }
        assertEquals(List.of("PUT /my-bucket/CSA/notes.txt"), requests);
    }
}
