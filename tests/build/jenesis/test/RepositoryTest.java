package build.jenesis.test;

import module java.base;
import module jdk.httpserver;
import module org.junit.jupiter.api;
import build.jenesis.Environment;
import build.jenesis.Repository;
import build.jenesis.RepositoryItem;
import build.jenesis.SequencedProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class RepositoryTest {

    private final Map<String, String> settings = new HashMap<>();

    @TempDir
    private Path folder;

    @AfterEach
    public void clear() {
        settings.remove("repository.insecure");
        settings.remove("repository.retries");
        settings.remove("repository.backoff");
        settings.remove("repository.read");
    }

    @Test
    public void a_token_of_the_environment_reaches_only_the_repositories_the_environment_names() {
        Repository.Credential credential = secret(Repository.Origin.ENVIRONMENT);

        assertThat(credential.grant(Repository.Origin.ENVIRONMENT)).isEqualTo(credential);
        assertThat(credential.grant(Repository.Origin.USER).source())
                .as("a url a property names does not receive an ambient credential")
                .isEqualTo(new Repository.Credential.Source.Absent());
        assertThat(credential.grant(Repository.Origin.PROJECT).source())
                .isEqualTo(new Repository.Credential.Source.Absent());
        assertThat(credential.grant(Repository.Origin.DEFAULT).source())
                .isEqualTo(new Repository.Credential.Source.Absent());
    }

    @Test
    public void a_token_the_user_names_reaches_what_the_user_and_the_environment_name() {
        Repository.Credential credential = secret(Repository.Origin.USER);

        assertThat(credential.grant(Repository.Origin.USER)).isEqualTo(credential);
        assertThat(credential.grant(Repository.Origin.ENVIRONMENT)).isEqualTo(credential);
    }

    @Test
    public void no_token_reaches_a_repository_that_a_project_named() {
        assertThat(secret(Repository.Origin.USER).grant(Repository.Origin.PROJECT).source())
                .as("a url from a file the project provides is never handed a credential")
                .isEqualTo(new Repository.Credential.Source.Absent());
    }

    @Test
    public void no_token_reaches_a_repository_that_no_configuration_named() {
        assertThat(secret(Repository.Origin.USER).grant(Repository.Origin.DEFAULT).source())
                .as("the built-in public repository is never handed a credential")
                .isEqualTo(new Repository.Credential.Source.Absent());
    }

    @Test
    public void a_token_a_project_named_is_never_handed_out() {
        Repository.Credential credential = secret(Repository.Origin.PROJECT);

        assertThat(credential.grant(Repository.Origin.USER).source())
                .isEqualTo(new Repository.Credential.Source.Absent());
        assertThat(credential.grant(Repository.Origin.ENVIRONMENT).source())
                .isEqualTo(new Repository.Credential.Source.Absent());
        assertThat(credential.grant(Repository.Origin.PROJECT).source())
                .isEqualTo(new Repository.Credential.Source.Absent());
    }

    @Test
    public void a_credential_without_a_source_authorizes_nothing() throws IOException {
        assertThat(Repository.Credential.NONE.grant(Repository.Origin.USER).authorization(connection())).isNull();
    }

    @Test
    public void a_token_is_sent_as_it_is_given() throws IOException {
        assertThat(secret(Repository.Origin.USER).authorization(connection())).isEqualTo("Bearer secret");
    }

    @Test
    public void a_credential_does_not_print_its_token() {
        assertThat(secret(Repository.Origin.USER).toString()).doesNotContain("secret");
        assertThat(secret(Repository.Origin.USER).source().toString()).doesNotContain("secret");
    }

    @Test
    public void a_credential_reads_a_setting_before_the_environment() {
        Repository.Credential credential = Repository.Credential.of(
                new Environment(Map.of("test.credential", "Bearer property")),
                "test.credential",
                "JENESIS_TEST_CREDENTIAL_THAT_IS_NOT_SET");

        assertThat(credential.source()).isEqualTo(new Repository.Credential.Source.Token("Bearer property"));
        assertThat(credential.origin()).isEqualTo(Repository.Origin.USER);
    }

    @Test
    public void an_origin_names_the_settings_a_project_supplied() {
        Environment environment = new Environment(Map.of("make.provided", "module.uri, test.sample"));
        assertThat(Repository.Origin.of(environment, "module.uri")).isEqualTo(Repository.Origin.PROJECT);
        assertThat(Repository.Origin.of(environment, "test.sample")).isEqualTo(Repository.Origin.PROJECT);
        assertThat(Repository.Origin.of(environment, "maven.uri")).isEqualTo(Repository.Origin.USER);
    }

    @Test
    public void an_origin_is_the_user_where_no_project_file_supplied_a_setting() {
        assertThat(Repository.Origin.of(new Environment(Map.of()), "maven.uri"))
                .isEqualTo(Repository.Origin.USER);
    }

    private static Repository.Credential secret(Repository.Origin origin) {
        return new Repository.Credential(new Repository.Credential.Source.Token("Bearer secret"), origin);
    }

    private Repository.Connection connection() {
        return Repository.Connection.ofEnvironment(new Environment(settings));
    }

    private HttpServer serve(IntFunction<Integer> statusOfHit, Map<String, String> headers, AtomicInteger hits) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            int status = statusOfHit.apply(hits.incrementAndGet());
            headers.forEach((key, value) -> exchange.getResponseHeaders().set(key, value));
            byte[] body = status == 200 ? "payload".getBytes(StandardCharsets.UTF_8) : new byte[0];
            exchange.sendResponseHeaders(status, status == 200 ? body.length : -1);
            if (status == 200) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        server.start();
        return server;
    }

    @Test
    public void open_retries_a_server_error_until_success() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = serve(hit -> hit < 3 ? 502 : 200, Map.of(), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            try (InputStream stream = Repository.open(connection().retries(2).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE)) {
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("payload");
            }
            assertThat(hits.get()).isEqualTo(3);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_gives_up_after_the_configured_retries() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = serve(_ -> 502, Map.of(), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(connection().retries(1).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE).close())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("502");
            assertThat(hits.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_names_a_mirror_when_the_server_keeps_limiting_requests() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = serve(_ -> 429, Map.of(), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(connection().retries(1).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE).close())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("429 Too Many Requests after 2 attempt(s)")
                    .hasMessageContaining("configure a mirror of this repository")
                    .as("a repository of any kind answers this way, so the advice names no repository's setting")
                    .hasMessageNotContaining("jenesis.maven.uri");
            assertThat(hits.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_times_out_on_a_stalled_server() throws IOException {
        settings.put("repository.insecure", "true");
        settings.put("repository.read", "200");
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        CountDownLatch release = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(connection().retries(0).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE).close())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("/artifact.jar")
                    .hasCauseInstanceOf(SocketTimeoutException.class);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    public void open_reads_a_file_but_fetches_nothing_over_the_network_while_offline() throws IOException {
        settings.put("repository.insecure", "true");
        settings.put("repository.offline", "true");
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = serve(_ -> 200, Map.of(), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(connection(), uri, Repository.Credential.NONE).close())
                    .as("offline reads as a network that cannot be reached, so a cached fallback still answers")
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining(uri.toString())
                    .hasMessageContaining("-Djenesis.repository.offline=true");
            assertThat(hits.get()).as("no request leaves the machine").isZero();
        } finally {
            server.stop(0);
        }
        Path file = Files.writeString(folder.resolve("artifact.jar"), "local");
        try (InputStream stream = Repository.open(connection(), file.toUri(), Repository.Credential.NONE)) {
            assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("local");
        }
    }

    @Test
    public void open_refuses_a_redirect_to_a_file_uri() throws IOException {
        Path secret = Files.writeString(folder.resolve("secret.txt"), "top-secret");
        assertRedirectRefused(secret.toUri().toString());
    }

    @Test
    public void open_refuses_a_redirect_to_a_jar_uri_that_would_read_a_local_file() throws IOException {
        Path secret = Files.writeString(folder.resolve("secret.txt"), "top-secret");
        assertRedirectRefused("jar:" + secret.toUri() + "!/");
    }

    @Test
    public void open_refuses_a_redirect_to_any_scheme_but_http_or_https() throws IOException {
        assertRedirectRefused("ftp://localhost/artifact.jar");
    }

    private void assertRedirectRefused(String target) throws IOException {
        settings.put("repository.insecure", "true");
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Location", target);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(connection().retries(0).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE).close())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Refusing to follow a redirect to " + target)
                    .hasMessageContaining("only followed to an http or https location");
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_keeps_the_token_on_the_origin_but_strips_it_after_a_cross_origin_redirect() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicReference<String> originToken = new AtomicReference<>();
        AtomicBoolean mirrorSawToken = new AtomicBoolean(true);
        HttpServer mirror = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        mirror.createContext("/", exchange -> {
            mirrorSawToken.set(exchange.getRequestHeaders().containsKey("Authorization"));
            byte[] body = "payload".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            exchange.close();
        });
        mirror.start();
        HttpServer origin = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        origin.createContext("/", exchange -> {
            originToken.set(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getResponseHeaders().set("Location",
                    "http://localhost:" + mirror.getAddress().getPort() + "/artifact.jar");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        origin.start();
        try {
            URI uri = URI.create("http://localhost:" + origin.getAddress().getPort() + "/artifact.jar");
            try (InputStream stream = Repository.open(connection().retries(0).backoff(Duration.ofMillis(1)), uri, secret(Repository.Origin.USER))) {
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("payload");
            }
            assertThat(originToken.get()).isEqualTo("Bearer secret");
            assertThat(mirrorSawToken.get()).as("token must not leak to a different-origin mirror").isFalse();
        } finally {
            origin.stop(0);
            mirror.stop(0);
        }
    }

    @Test
    public void accepts_a_self_signed_certificate_only_where_insecure_allows_it() throws Exception {
        char[] password = "test-store-password".toCharArray();
        Path store = folder.resolve("server.p12");
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        int code = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", windows ? "keytool.exe" : "keytool").toString(),
                "-genkeypair",
                "-alias", "server",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "1",
                "-dname", "CN=elsewhere.invalid",
                "-keystore", store.toString(),
                "-storetype", "PKCS12",
                "-storepass", new String(password))
                .redirectErrorStream(true)
                .start()
                .waitFor();
        assertThat(code).as("keytool generated a throwaway key store").isZero();
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, password);
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, password);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        HttpsServer server = HttpsServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        server.createContext("/", exchange -> {
            byte[] body = "jar".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("https://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(new Repository.Connection().retries(0), uri, Repository.Credential.NONE).close())
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("jenesis.repository.insecure");
            try (InputStream in = Repository.open(new Repository.Connection().retries(0).insecure(true), uri, Repository.Credential.NONE)) {
                assertThat(in)
                        .as("a certificate signed by nobody and naming another host is accepted where insecure allows it")
                        .hasContent("jar");
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_refuses_an_insecure_scheme_without_the_opt_in() {
        URI uri = URI.create("http://localhost:1/artifact.jar");
        assertThatThrownBy(() -> Repository.open(connection().retries(0).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE).close())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("insecure scheme");
    }

    @Test
    public void open_does_not_retry_a_missing_resource() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = serve(_ -> 404, Map.of(), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            assertThatThrownBy(() -> Repository.open(connection().retries(2).backoff(Duration.ofMillis(1)), uri, Repository.Credential.NONE).close())
                    .isInstanceOf(FileNotFoundException.class);
            assertThat(hits.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_honors_the_retry_after_header() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = serve(hit -> hit < 2 ? 429 : 200, Map.of("Retry-After", "0"), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            try (InputStream stream = Repository.open(connection().retries(2).backoff(Duration.ofSeconds(30)), uri, Repository.Credential.NONE)) {
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("payload");
            }
            assertThat(hits.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void open_honors_the_retry_after_http_date_form() throws IOException {
        settings.put("repository.insecure", "true");
        AtomicInteger hits = new AtomicInteger();
        String past = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        HttpServer server = serve(hit -> hit < 2 ? 429 : 200, Map.of("Retry-After", past), hits);
        try {
            URI uri = URI.create("http://localhost:" + server.getAddress().getPort() + "/artifact.jar");
            long start = System.nanoTime();
            try (InputStream stream = Repository.open(connection().retries(2).backoff(Duration.ofSeconds(30)), uri, Repository.Credential.NONE)) {
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("payload");
            }
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            assertThat(elapsedMillis)
                    .as("a past HTTP-date Retry-After yields no wait, overriding the 30s backoff")
                    .isLessThan(5_000);
            assertThat(hits.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void a_connection_rides_out_an_outage_of_several_seconds_by_default() {
        assertThat(new Repository.Connection())
                .isEqualTo(new Repository.Connection(4, Duration.ofMillis(500), false, 10_000, 30_000, false));
    }

    @Test
    public void connection_defaults_read_the_keys_they_are_given() {
        assertThat(Repository.Connection.ofEnvironment(new Environment(Map.of("repository.retries", "7", "repository.backoff", "9", "repository.read", "5000"))))
                .isEqualTo(new Repository.Connection(7, Duration.ofMillis(9), false, 10_000, 5_000, false));
        assertThat(Repository.Connection.ofEnvironment(new Environment(Map.of("repository.retries", "7", "repository.backoff", "9", "repository.read", "5000"))).retries(1))
                .isEqualTo(new Repository.Connection(1, Duration.ofMillis(9), false, 10_000, 5_000, false));
        assertThat(Repository.Connection.ofEnvironment(new Environment(Map.of("repository.retries", "7", "repository.backoff", "9", "repository.read", "5000"))).backoff(Duration.ofMillis(2)))
                .isEqualTo(new Repository.Connection(7, Duration.ofMillis(2), false, 10_000, 5_000, false));
        assertThat(Repository.Connection.ofEnvironment(new Environment(Map.of("repository.offline", "true"))))
                .isEqualTo(new Repository.Connection().offline(true));
    }

    @Test
    public void retry_after_millis_parses_seconds_http_date_and_falls_back() {
        assertThat(Repository.retryAfterMillis("5", 999)).isEqualTo(5_000);
        assertThat(Repository.retryAfterMillis("120", 999)).isEqualTo(30_000);
        assertThat(Repository.retryAfterMillis(null, 777)).isEqualTo(777);
        assertThat(Repository.retryAfterMillis("garbage", 777)).isEqualTo(777);
        String past = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        assertThat(Repository.retryAfterMillis(past, 777)).isEqualTo(0);
    }

    @Test
    public void ofProperties_passes_folder_to_resolver_for_relative_values() throws IOException {
        Path target = folder.resolve("artifact.jar");
        Files.writeString(target, "bytes");
        SequencedProperties identity = new SequencedProperties();
        identity.setProperty("module/foo", "artifact.jar");
        identity.store(folder.resolve("identity.properties"));

        Map<String, Repository> repositories = Repository.ofProperties("identity.properties",
                List.of(folder),
                (resolverFolder, value) -> resolverFolder.resolve(value).toUri(),
                null);

        assertThat(repositories).containsOnlyKeys("module");
        Optional<RepositoryItem> item = repositories.get("module").fetch(Runnable::run, "foo");
        assertThat(item).isPresent();
        assertThat(item.get().file()).contains(target);
    }

    @Test
    public void ofProperties_lets_resolver_pass_through_absolute_uris_unchanged() throws IOException {
        SequencedProperties uris = new SequencedProperties();
        uris.setProperty("module/foo", "https://example.test/foo.jar");
        uris.store(folder.resolve("uris.properties"));

        Map<String, Repository> repositories = Repository.ofProperties("uris.properties",
                List.of(folder),
                (_, value) -> URI.create(value),
                null);

        assertThat(repositories).containsOnlyKeys("module");
        Optional<RepositoryItem> item = repositories.get("module").fetch(Runnable::run, "foo");
        assertThat(item).isPresent();
    }

    @Test
    public void ofUris_without_version_resolver_does_not_attempt_fallback() throws IOException {
        URI bare = URI.create("https://example.test/other/foo.jar");
        Repository repository = Repository.ofUris(Map.of("foo", bare), null, Repository.Connection.ofEnvironment(new Environment(settings)), null);
        assertThat(repository.fetch(Runnable::run, "foo/9.9")).isEmpty();
    }

    @Test
    public void ofUris_with_version_resolver_falls_back_via_supplied_substitution() throws IOException {
        URI bare = URI.create("https://example.test/other/foo.jar");
        Repository repository = Repository.ofUris(Map.of("foo", bare),
                (BiFunction<URI, String, Optional<URI>> & Serializable) (uri, _) -> Optional.of(uri),
                Repository.Connection.ofEnvironment(new Environment(settings)),
                null);
        Optional<RepositoryItem> item = repository.fetch(Runnable::run, "foo/9.9");
        assertThat(item).isPresent();
    }

    @Test
    public void ofUris_with_version_resolver_returning_empty_misses_instead_of_serving_bare_url() throws IOException {
        URI bare = URI.create("https://example.test/other/foo.jar");
        Repository repository = Repository.ofUris(Map.of("foo", bare),
                (BiFunction<URI, String, Optional<URI>> & Serializable) (_, _) -> Optional.empty(),
                Repository.Connection.ofEnvironment(new Environment(settings)),
                null);
        assertThat(repository.fetch(Runnable::run, "foo/9.9")).isEmpty();
    }

    @Test
    public void cached_does_not_cache_internal_items_and_preserves_the_flag() throws IOException {
        Path source = Files.writeString(folder.resolve("live.jar"), "live");
        Path cache = Files.createDirectory(folder.resolve("cache"));
        Repository underlying = (_, _, _) -> Optional.of(RepositoryItem.ofFile(source, true));

        Optional<RepositoryItem> item = underlying.cached(cache).fetch(Runnable::run, "module/foo/1.0");

        assertThat(item).isPresent();
        assertThat(item.get().internal()).isTrue();
        assertThat(item.get().file()).contains(source);
        assertThat(cache.toFile().list()).isEmpty();
    }

    @Test
    public void cached_copies_external_items_into_the_cache() throws IOException {
        Path source = Files.writeString(folder.resolve("remote.jar"), "remote");
        Path cache = Files.createDirectory(folder.resolve("cache"));
        Repository underlying = (_, _, _) -> Optional.of(RepositoryItem.ofFile(source, false));

        Optional<RepositoryItem> item = underlying.cached(cache).fetch(Runnable::run, "module/foo/1.0");

        assertThat(item).isPresent();
        assertThat(item.get().internal()).isFalse();
        assertThat(item.get().file()).isPresent();
        assertThat(item.get().file().get().getParent()).isEqualTo(cache);
        assertThat(cache.toFile().list()).isNotEmpty();
    }

    @Test
    public void cached_references_local_items_in_place_without_caching() throws IOException {
        Path source = Files.writeString(folder.resolve("local.jar"), "local");
        Path cache = Files.createDirectory(folder.resolve("cache"));
        Repository underlying = (_, _, _) -> Optional.of(new RepositoryItem() {
            @Override
            public Optional<Path> file() {
                return Optional.of(source);
            }

            @Override
            public boolean local() {
                return true;
            }

            @Override
            public InputStream toInputStream() throws IOException {
                return Files.newInputStream(source);
            }
        });

        Optional<RepositoryItem> item = underlying.cached(cache).fetch(Runnable::run, "module/foo/1.0");

        assertThat(item).isPresent();
        assertThat(item.get().file()).contains(source);
        assertThat(item.get().internal()).isFalse();
        assertThat(item.get().local()).isFalse();
        assertThat(cache.toFile().list()).isEmpty();
    }

    @Test
    public void cached_local_item_skips_inner_cache_but_outer_cache_snapshots_it() throws IOException {
        Path source = Files.writeString(folder.resolve("local.jar"), "local");
        Path inner = Files.createDirectory(folder.resolve("inner"));
        Path outer = Files.createDirectory(folder.resolve("outer"));
        Repository underlying = (_, _, _) -> Optional.of(new RepositoryItem() {
            @Override
            public Optional<Path> file() {
                return Optional.of(source);
            }

            @Override
            public boolean local() {
                return true;
            }

            @Override
            public InputStream toInputStream() throws IOException {
                return Files.newInputStream(source);
            }
        });

        Optional<RepositoryItem> item = underlying.cached(inner).cached(outer).fetch(Runnable::run, "module/foo/1.0");

        assertThat(item).isPresent();
        assertThat(item.get().file()).isPresent();
        assertThat(item.get().file().get().getParent()).isEqualTo(outer);
        assertThat(inner.toFile().list()).isEmpty();
        assertThat(outer.toFile().list()).isNotEmpty();
    }

    @Test
    public void materialized_snapshots_local_items_into_the_folder() throws IOException {
        Path source = Files.writeString(folder.resolve("local.jar"), "local");
        Path snapshot = Files.createDirectory(folder.resolve("snapshot"));
        Repository underlying = (_, _, _) -> Optional.of(new RepositoryItem() {
            @Override
            public Optional<Path> file() {
                return Optional.of(source);
            }

            @Override
            public boolean local() {
                return true;
            }

            @Override
            public InputStream toInputStream() throws IOException {
                return Files.newInputStream(source);
            }
        });

        Optional<RepositoryItem> item = underlying.materialized(snapshot).fetch(Runnable::run, "module/foo/1.0");

        assertThat(item).isPresent();
        assertThat(item.get().file()).isPresent();
        assertThat(item.get().file().get().getParent()).isEqualTo(snapshot);
        assertThat(item.get().file().get()).hasContent("local");
        assertThat(snapshot.toFile().list()).isNotEmpty();
    }

    @Test
    public void materialized_keeps_internal_items_in_place_and_preserves_the_flag() throws IOException {
        Path source = Files.writeString(folder.resolve("live.jar"), "live");
        Path snapshot = Files.createDirectory(folder.resolve("snapshot"));
        Repository underlying = (_, _, _) -> Optional.of(RepositoryItem.ofFile(source, true));

        Optional<RepositoryItem> item = underlying.materialized(snapshot).fetch(Runnable::run, "module/foo/1.0");

        assertThat(item).isPresent();
        assertThat(item.get().internal()).isTrue();
        assertThat(item.get().file()).contains(source);
        assertThat(snapshot.toFile().list()).isEmpty();
    }

    @Test
    public void cached_failed_stream_copy_leaves_no_file_at_the_target() throws IOException {
        Path cache = Files.createDirectory(folder.resolve("cache"));
        RepositoryItem failing = () -> new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("interrupted");
            }
        };
        Repository underlying = (_, _, _) -> Optional.of(failing);

        assertThatThrownBy(() -> underlying.cached(cache).fetch(Runnable::run, "module/foo/1.0"))
                .isInstanceOf(IOException.class);

        assertThat(cache.toFile().list()).isEmpty();
    }
}
