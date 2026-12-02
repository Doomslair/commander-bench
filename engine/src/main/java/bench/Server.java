package bench;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Local HTTP server: serves the dashboard and a small JSON API. Jobs run one at a time on a background thread
 * (each job runs its games in parallel); results are written under the runs directory as they progress.
 *
 * Binds to 127.0.0.1 by default. There is no authentication: do not expose it publicly as is.
 */
public final class Server {
    private static Path runsDir;
    private static Path dashboardDir;
    private static final ExecutorService JOBS = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bench-jobs");
        t.setDaemon(true);
        return t;
    });
    private static final Map<String, Object> LIVE = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST_SAVE = new ConcurrentHashMap<>();

    private Server() { }

    public static void start(int port, Path runs, Path dashboard, String host) throws IOException {
        ForgeRuntime.init();
        runsDir = runs.toAbsolutePath();
        dashboardDir = dashboard.toAbsolutePath();
        Files.createDirectories(runsDir);
        markInterrupted();
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/api/", Server::api);
        server.createContext("/", Server::staticFile);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("Commander Bench dashboard: http://" + host + ":" + port + "/  (runs in " + runsDir + ")");
        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs left "running" by a previous server process cannot resume: mark them. */
    private static void markInterrupted() throws IOException {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(runsDir)) {
            for (Path d : ds) {
                Path f = d.resolve("result.json");
                if (!Files.exists(f)) {
                    continue;
                }
                JsonObject o = Json.GSON.fromJson(Files.readString(f), JsonObject.class);
                String st = o.has("status") ? o.get("status").getAsString() : "";
                if (st.equals("running") || st.equals("queued")) {
                    o.addProperty("status", "interrupted");
                    o.addProperty("error", "The server stopped before this run finished. Start it again.");
                    Files.writeString(f, Json.GSON.toJson(o));
                }
            }
        }
    }

    // ------------------------------------------------------------------ static files

    private static void staticFile(HttpExchange ex) throws IOException {
        String p = URLDecoder.decode(ex.getRequestURI().getPath(), StandardCharsets.UTF_8);
        if (p.equals("/")) {
            p = "/index.html";
        }
        Path f = dashboardDir.resolve(p.substring(1)).normalize();
        if (!f.startsWith(dashboardDir) || !Files.isRegularFile(f)) {
            send(ex, 404, "text/plain", "not found");
            return;
        }
        String type = p.endsWith(".html") ? "text/html; charset=utf-8" : p.endsWith(".js") ? "text/javascript; charset=utf-8"
                : p.endsWith(".css") ? "text/css; charset=utf-8" : "application/octet-stream";
        send(ex, 200, type, Files.readAllBytes(f));
    }

    // ------------------------------------------------------------------ API

    private static void api(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            List<String> parts = new ArrayList<>(Arrays.asList(path.substring(5).split("/")));
            parts.removeIf(String::isEmpty);
            String head = parts.isEmpty() ? "" : parts.get(0);
            switch (head) {
                case "info":
                    json(ex, 200, info());
                    return;
                case "check": {
                    JsonObject body = body(ex);
                    json(ex, 200, DeckImport.parse(str(body, "decklist"), str(body, "commander")));
                    return;
                }
                case "precons": {
                    if (parts.size() == 1) {
                        List<String> names = new ArrayList<>();
                        for (File f : PodRunner.pool(null)) {
                            names.add(f.getName().replace(".dck", ""));
                        }
                        json(ex, 200, names);
                    } else {
                        File f = new File(PodRunner.preconDir(), parts.get(1) + ".dck");
                        if (!f.getCanonicalPath().startsWith(PodRunner.preconDir().getCanonicalPath()) || !f.isFile()) {
                            json(ex, 404, Map.of("error", "unknown precon"));
                            return;
                        }
                        send(ex, 200, "text/plain; charset=utf-8", preconAsText(f));
                    }
                    return;
                }
                case "goldfish":
                    if (method.equals("POST")) {
                        json(ex, 200, Map.of("id", submitGoldfish(body(ex))));
                        return;
                    }
                    break;
                case "pods":
                    if (method.equals("POST")) {
                        json(ex, 200, Map.of("id", submitPods(body(ex))));
                        return;
                    }
                    break;
                case "runs":
                    if (parts.size() == 1) {
                        json(ex, 200, listRuns());
                        return;
                    }
                    runEndpoint(ex, parts, q);
                    return;
                case "compare": {
                    GoldfishRunner.RunResult a = loadGoldfish(q.get("a"));
                    GoldfishRunner.RunResult b = loadGoldfish(q.get("b"));
                    if (a == null || b == null) {
                        json(ex, 404, Map.of("error", "run not found"));
                        return;
                    }
                    Report.Comparison c = Report.compare(a, b);
                    if ("csv".equals(q.get("format"))) {
                        download(ex, "compare-" + a.id + "-vs-" + b.id + ".csv", "text/csv", Report.compareCsv(c));
                    } else {
                        json(ex, 200, c);
                    }
                    return;
                }
                default:
                    break;
            }
            json(ex, 404, Map.of("error", "unknown endpoint"));
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            json(ex, 500, Map.of("error", String.valueOf(e)));
        }
    }

    private static Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("engine", "Forge");
        m.put("forgeVersion", ForgeRuntime.forgeVersion());
        m.put("forgeCommit", System.getProperty("bench.forgeCommit", "unknown"));
        m.put("cards", ForgeRuntime.cardCount());
        m.put("precons", PodRunner.pool(null).size());
        m.put("cores", Runtime.getRuntime().availableProcessors());
        m.put("where", "Local JVM (Java " + System.getProperty("java.version") + ", " + System.getProperty("os.name") + ")");
        m.put("goldfishDefaults", new GoldfishConfig());
        m.put("podDefaults", new PodConfig());
        return m;
    }

    private static String preconAsText(File f) throws IOException {
        StringBuilder sb = new StringBuilder();
        String section = null;
        for (String line : Files.readAllLines(f.toPath())) {
            String l = line.trim();
            if (l.equalsIgnoreCase("[Commander]")) {
                sb.append("Commander\n");
                section = "c";
            } else if (l.equalsIgnoreCase("[Main]")) {
                sb.append("\nDeck\n");
                section = "m";
            } else if (l.startsWith("[")) {
                section = null;
            } else if (section != null && !l.isEmpty()) {
                int bar = l.indexOf('|');
                String card = bar > 0 ? l.substring(0, bar) : l;
                // Forge marks foil printings with a trailing '+'; it is not part of the card name.
                sb.append(card.endsWith("+") ? card.substring(0, card.length() - 1) : card).append('\n');
            }
        }
        return sb.toString();
    }

    private static String newId(String kind) {
        return kind + "-" + Instant.now().toString().replaceAll("[:.]", "").replace("T", "-").substring(0, 17) + "-"
                + Integer.toHexString(new Random().nextInt(0x10000));
    }

    private static String submitGoldfish(JsonObject body) throws IOException {
        GoldfishConfig cfg = body.has("config") ? Json.GSON.fromJson(body.get("config"), GoldfishConfig.class) : new GoldfishConfig();
        if (!body.has("config") || !body.getAsJsonObject("config").has("threads")) {
            cfg.threads = Runtime.getRuntime().availableProcessors();
        }
        String alignTo = str(body, "alignTo");
        List<String> alignList = null;
        if (alignTo != null && !alignTo.isBlank()) {
            GoldfishRunner.RunResult base = loadGoldfish(alignTo);
            if (base == null) {
                throw new IllegalArgumentException("baseline run not found: " + alignTo);
            }
            // A revision is benchmarked on the baseline's exact settings and seeds so the comparison is matched.
            GoldfishConfig b = base.config;
            String policy = cfg.unsupportedPolicy;
            int threads = cfg.threads;
            cfg = Json.GSON.fromJson(Json.GSON.toJson(b), GoldfishConfig.class);
            cfg.unsupportedPolicy = policy;
            cfg.threads = threads;
            alignList = base.deck.main;
        }
        cfg.commander = str(body, "commander");
        cfg.validate();
        DeckImport.Result deck = DeckImport.parse(str(body, "decklist"), cfg.commander);
        String label = str(body, "label");
        if (label != null && !label.isBlank()) {
            deck.name = label;
        }
        String id = newId("goldfish");
        Path dir = runsDir.resolve(id);
        Files.createDirectories(dir);
        GoldfishRunner.RunResult r = new GoldfishRunner.RunResult();
        r.id = id;
        r.label = deck.name;
        r.created = Instant.now().toString();
        r.alignedTo = alignList == null ? null : alignTo;
        r.config = cfg;
        r.deck = GoldfishRunner.deckInfo(deck, cfg);
        Json.write(dir.resolve("result.json"), r);
        LIVE.put(id, r);
        final GoldfishConfig fcfg = cfg;
        final List<String> falign = alignList;
        JOBS.submit(() -> {
            try {
                GoldfishRunner.run(deck, fcfg, falign, dir, r, x -> save(dir, x, false));
            } catch (Throwable e) {
                r.status = "failed";
                r.error = String.valueOf(e);
            }
            save(dir, r, true);
            LIVE.remove(id);
        });
        return id;
    }

    private static String submitPods(JsonObject body) throws IOException {
        PodConfig cfg = body.has("config") ? Json.GSON.fromJson(body.get("config"), PodConfig.class) : new PodConfig();
        if (!body.has("config") || !body.getAsJsonObject("config").has("threads")) {
            cfg.threads = Runtime.getRuntime().availableProcessors();
        }
        cfg.commander = str(body, "commander");
        cfg.validate();
        DeckImport.Result deck = DeckImport.parse(str(body, "decklist"), cfg.commander);
        String label = str(body, "label");
        if (label != null && !label.isBlank()) {
            deck.name = label;
        }
        String id = newId("pods");
        Path dir = runsDir.resolve(id);
        Files.createDirectories(dir);
        PodRunner.PodResult r = new PodRunner.PodResult();
        r.id = id;
        r.label = deck.name;
        r.created = Instant.now().toString();
        r.config = cfg;
        r.deck = GoldfishRunner.deckInfo(deck, new GoldfishConfig());
        Json.write(dir.resolve("result.json"), r);
        LIVE.put(id, r);
        JOBS.submit(() -> {
            try {
                PodRunner.run(deck, cfg, dir, r, x -> save(dir, x, false));
            } catch (Throwable e) {
                r.status = "failed";
                r.error = String.valueOf(e);
            }
            save(dir, r, true);
            LIVE.remove(id);
        });
        return id;
    }

    private static void save(Path dir, Object r, boolean force) {
        String key = dir.toString();
        long now = System.currentTimeMillis();
        Long last = LAST_SAVE.get(key);
        if (!force && last != null && now - last < 3000) {
            return;
        }
        LAST_SAVE.put(key, now);
        try {
            synchronized (r) {
                Json.write(dir.resolve("result.json"), r);
            }
        } catch (IOException e) {
            System.err.println("could not save " + dir + ": " + e);
        }
    }

    private static List<Map<String, Object>> listRuns() throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(runsDir)) {
            for (Path d : ds) {
                Path f = d.resolve("result.json");
                if (!Files.exists(f)) {
                    continue;
                }
                JsonObject o;
                Object live = LIVE.get(d.getFileName().toString());
                if (live != null) {
                    synchronized (live) {
                        o = Json.GSON.toJsonTree(live).getAsJsonObject();
                    }
                } else {
                    o = Json.GSON.fromJson(Files.readString(f), JsonObject.class);
                }
                Map<String, Object> m = new LinkedHashMap<>();
                for (String k : List.of("id", "kind", "label", "created", "status", "error", "elapsedMs", "alignedTo")) {
                    JsonElement e = o.get(k);
                    m.put(k, e == null || e.isJsonNull() ? null : e.getAsString());
                }
                m.put("progress", Json.GSON.fromJson(o.get("progress"), Map.class));
                if (o.has("deck") && o.get("deck").isJsonObject()) {
                    JsonObject dk = o.getAsJsonObject("deck");
                    m.put("deck", dk.has("name") ? dk.get("name").getAsString() : "");
                    m.put("deckHash", dk.has("hash") ? dk.get("hash").getAsString() : "");
                }
                if (o.has("config") && o.get("config").isJsonObject()) {
                    JsonObject c = o.getAsJsonObject("config");
                    m.put("trials", c.has("trials") ? c.get("trials").getAsInt() : null);
                }
                out.add(m);
            }
        }
        out.sort((a, b) -> String.valueOf(b.get("created")).compareTo(String.valueOf(a.get("created"))));
        return out;
    }

    private static void runEndpoint(HttpExchange ex, List<String> parts, Map<String, String> q) throws IOException {
        String id = parts.get(1);
        if (!id.matches("[A-Za-z0-9-]+")) {
            json(ex, 400, Map.of("error", "bad id"));
            return;
        }
        Path dir = runsDir.resolve(id);
        Path f = dir.resolve("result.json");
        if (!Files.exists(f)) {
            json(ex, 404, Map.of("error", "run not found"));
            return;
        }
        String sub = parts.size() > 2 ? parts.get(2) : "";
        switch (sub) {
            case "": {
                Object live = LIVE.get(id);
                if (live != null) {
                    synchronized (live) {
                        json(ex, 200, live);
                    }
                } else {
                    send(ex, 200, "application/json", Files.readAllBytes(f));
                }
                return;
            }
            case "export.json":
                download(ex, id + ".json", "application/json", Files.readString(f));
                return;
            case "export.csv": {
                GoldfishRunner.RunResult r = loadGoldfish(id);
                if (r == null || !"goldfish".equals(r.kind)) {
                    download(ex, id + ".csv", "text/csv", podCsv(Json.read(f, PodRunner.PodResult.class)));
                } else {
                    download(ex, id + ".csv", "text/csv", Report.csv(r));
                }
                return;
            }
            case "log": {
                String name = parts.size() > 3 ? parts.get(3) : "";
                if (!name.matches("[A-Za-z0-9.-]+\\.txt\\.gz")) {
                    json(ex, 400, Map.of("error", "bad log name"));
                    return;
                }
                Path lf = dir.resolve("logs").resolve(name);
                if (!Files.exists(lf)) {
                    json(ex, 404, Map.of("error", "log not kept"));
                    return;
                }
                try (InputStream in = new GZIPInputStream(Files.newInputStream(lf))) {
                    send(ex, 200, "text/plain; charset=utf-8", in.readAllBytes());
                }
                return;
            }
            default:
                json(ex, 404, Map.of("error", "unknown run endpoint"));
        }
    }

    static String podCsv(PodRunner.PodResult r) {
        StringBuilder sb = new StringBuilder("seed,pilot_seat,seats,result,winner,reason,game_turns,pilot_turns,damage_dealt_by_pilot\n");
        for (PodRunner.PodTrial t : r.trials) {
            sb.append(t.seed).append(',').append(t.pilotSeat).append(',').append(Report.csvCell(String.join(" | ", t.seats))).append(',')
                    .append(t.result).append(',').append(Report.csvCell(t.winner)).append(',').append(Report.csvCell(t.reason)).append(',')
                    .append(t.gameTurns).append(',').append(t.pilotTurns).append(',').append(t.damageDealtByPilot).append('\n');
        }
        return sb.toString();
    }

    static GoldfishRunner.RunResult loadGoldfish(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9-]+")) {
            return null;
        }
        Object live = LIVE.get(id);
        if (live instanceof GoldfishRunner.RunResult r) {
            return r;
        }
        Path f = runsDir.resolve(id).resolve("result.json");
        if (!Files.exists(f)) {
            return null;
        }
        String txt = Files.readString(f);
        JsonObject o = Json.GSON.fromJson(txt, JsonObject.class);
        if (!o.has("kind") || !"goldfish".equals(o.get("kind").getAsString())) {
            return null;
        }
        return Json.GSON.fromJson(txt, GoldfishRunner.RunResult.class);
    }

    // ------------------------------------------------------------------ helpers

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) {
            return m;
        }
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0) {
                m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    private static JsonObject body(HttpExchange ex) throws IOException {
        byte[] b = ex.getRequestBody().readNBytes(2_000_000);
        JsonObject o = Json.GSON.fromJson(new String(b, StandardCharsets.UTF_8), JsonObject.class);
        if (o == null) {
            throw new IllegalArgumentException("empty request body");
        }
        return o;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static void json(HttpExchange ex, int code, Object o) throws IOException {
        send(ex, code, "application/json; charset=utf-8", Json.GSON.toJson(o));
    }

    private static void download(HttpExchange ex, String name, String type, String body) throws IOException {
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + name + "\"");
        send(ex, 200, type + "; charset=utf-8", body);
    }

    private static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        send(ex, code, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }
}
