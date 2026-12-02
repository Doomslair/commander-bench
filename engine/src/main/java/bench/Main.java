package bench;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Command-line entry point. Run through scripts/run.sh, which sets the working directory Forge needs. */
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            return;
        }
        Map<String, String> opt = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (args[i].startsWith("--")) {
                String k = args[i].substring(2);
                String v = i + 1 < args.length && !args[i + 1].startsWith("--") ? args[++i] : "true";
                opt.put(k, v);
            } else if (!opt.containsKey("deck")) {
                opt.put("deck", args[i]); // a bare file name is the deck: "import mydeck.txt"
            }
        }
        switch (args[0]) {
            case "proof":
                Proof.main(new String[0]);
                break;
            case "server":
                Server.start(Integer.parseInt(opt.getOrDefault("port", "8787")),
                        path(opt.getOrDefault("runs", System.getProperty("bench.runs", "runs"))),
                        path(opt.getOrDefault("dashboard", System.getProperty("bench.dashboard", "dashboard"))),
                        opt.getOrDefault("host", "127.0.0.1"));
                break;
            case "import": {
                // Paste or file -> Forge's Commander deck folder, for playtesting in Forge's desktop game.
                String file = opt.get("deck");
                String text = (file == null || file.equals("-"))
                        ? new String(System.in.readAllBytes(), StandardCharsets.UTF_8)
                        : Files.readString(path(file), StandardCharsets.UTF_8);
                if (text.isBlank()) {
                    System.err.println("No decklist received.");
                    System.exit(2);
                }
                String name = opt.containsKey("name") ? opt.get("name") : (file == null || file.equals("-") ? null : deckName(file));
                quietlyInitForge();
                ForgeDeckImport.Outcome o = ForgeDeckImport.importText(text, name, opt.get("commander"),
                        opt.containsKey("allow-missing"), opt.containsKey("to") ? path(opt.get("to")) : null);
                ForgeDeckImport.print(o, System.out);
                System.exit(o.refusal == null ? 0 : 2);
                break;
            }
            case "check": {
                DeckImport.Result r = DeckImport.parse(Files.readString(path(opt.get("deck")), StandardCharsets.UTF_8), opt.get("commander"));
                System.out.println(Json.PRETTY.toJson(r));
                break;
            }
            case "goldfish": {
                ForgeRuntime.init();
                GoldfishRunner.RunResult base = opt.containsKey("align-to") ? Json.read(runFile(opt.get("align-to")), GoldfishRunner.RunResult.class) : null;
                // A revision reuses the baseline's seeds and settings unless overridden on the command line.
                GoldfishConfig cfg = opt.containsKey("config") ? Json.read(path(opt.get("config")), GoldfishConfig.class)
                        : base != null ? Json.GSON.fromJson(Json.GSON.toJson(base.config), GoldfishConfig.class) : new GoldfishConfig();
                if (base != null && !opt.containsKey("config")) cfg.unsupportedPolicy = "block";
                if (opt.containsKey("trials")) cfg.trials = Integer.parseInt(opt.get("trials"));
                if (opt.containsKey("seed")) cfg.baseSeed = Long.parseLong(opt.get("seed"));
                if (opt.containsKey("opponents")) cfg.opponents = Integer.parseInt(opt.get("opponents"));
                if (opt.containsKey("threads")) cfg.threads = Integer.parseInt(opt.get("threads"));
                if (opt.containsKey("objectives")) cfg.objectives = new ArrayList<>(List.of(opt.get("objectives").split(",")));
                if (opt.containsKey("switch")) cfg.switchTurns = parseInts(opt.get("switch"));
                if (opt.containsKey("checkpoints")) cfg.checkpoints = parseInts(opt.get("checkpoints"));
                if (opt.containsKey("remove-unsupported")) cfg.unsupportedPolicy = "remove";
                DeckImport.Result deck = DeckImport.parse(Files.readString(path(opt.get("deck")), StandardCharsets.UTF_8), opt.get("commander"));
                if ("Imported deck".equals(deck.name)) deck.name = deckName(opt.get("deck"));
                if (opt.containsKey("verify")) cfg.verifyCandidates = Integer.parseInt(opt.get("verify"));
                List<String> alignTo = base == null ? null : base.deck.main;
                String alignedTo = base == null ? null : base.id;
                Path out = path(opt.getOrDefault("out", "runs/cli-" + System.currentTimeMillis()));
                Files.createDirectories(out);
                GoldfishRunner.RunResult r = new GoldfishRunner.RunResult();
                r.id = out.getFileName().toString();
                r.created = java.time.Instant.now().toString();
                r.alignedTo = alignedTo;
                GoldfishRunner.run(deck, cfg, alignTo, out, r, p -> {
                    synchronized (p) {
                        System.err.printf("[%d/%d] %s%n", p.progress.done, p.progress.total, p.progress.current);
                    }
                });
                Json.write(out.resolve("result.json"), r);
                Files.writeString(out.resolve("result.csv"), Report.csv(r));
                System.out.println(Report.text(r));
                System.out.println("Wrote " + out.toAbsolutePath().resolve("result.json"));
                break;
            }
            case "compare": {
                GoldfishRunner.RunResult a = Json.read(runFile(opt.get("a")), GoldfishRunner.RunResult.class);
                GoldfishRunner.RunResult b = Json.read(runFile(opt.get("b")), GoldfishRunner.RunResult.class);
                Report.Comparison c = Report.compare(a, b);
                if (opt.containsKey("out")) {
                    Files.writeString(path(opt.get("out")), Report.compareCsv(c));
                }
                System.out.println(Report.compareText(c));
                break;
            }
            case "pods": {
                ForgeRuntime.init();
                PodConfig cfg = opt.containsKey("config") ? Json.read(path(opt.get("config")), PodConfig.class) : new PodConfig();
                if (opt.containsKey("trials")) cfg.trials = Integer.parseInt(opt.get("trials"));
                if (opt.containsKey("opponents")) cfg.opponents = Integer.parseInt(opt.get("opponents"));
                DeckImport.Result deck = DeckImport.parse(Files.readString(path(opt.get("deck")), StandardCharsets.UTF_8), opt.get("commander"));
                Path out = path(opt.getOrDefault("out", "runs/pods-" + System.currentTimeMillis()));
                Files.createDirectories(out);
                PodRunner.PodResult r = new PodRunner.PodResult();
                r.id = out.getFileName().toString();
                PodRunner.run(deck, cfg, out, r, p -> System.err.printf("[%d/%d] %s%n", p.progress.done, p.progress.total, p.progress.current));
                Json.write(out.resolve("result.json"), r);
                System.out.println(Json.PRETTY.toJson(r.summary));
                break;
            }
            default:
                usage();
        }
        System.exit(0);
    }

    /** Resolves a path given on the command line against the caller's directory (scripts/run.sh changes directory). */
    /** Loads Forge without its card-database chatter, for commands whose output a person reads. */
    static void quietlyInitForge() {
        java.io.PrintStream out = System.out;
        java.io.PrintStream err = System.err;
        java.io.PrintStream sink = new java.io.PrintStream(java.io.OutputStream.nullOutputStream());
        try {
            System.setOut(sink);
            System.setErr(sink);
            ForgeRuntime.init();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    /** A run given as its directory or its result.json. */
    static Path runFile(String p) {
        Path f = path(p);
        return Files.isDirectory(f) ? f.resolve("result.json") : f;
    }

    static Path path(String p) {
        Path given = Paths.get(p);
        if (given.isAbsolute()) {
            return given;
        }
        return Paths.get(System.getProperty("bench.cwd", ".")).resolve(given).normalize();
    }

    static String deckName(String file) {
        String n = Paths.get(file).getFileName().toString();
        return n.replaceFirst("\\.[A-Za-z0-9]+$", "");
    }

    static List<Integer> parseInts(String s) {
        List<Integer> l = new ArrayList<>();
        for (String p : s.split(",")) {
            l.add(Integer.parseInt(p.trim()));
        }
        return l;
    }

    static void usage() {
        System.out.println("usage: run.sh <command> [options]\n"
                + "  server   [--port 8787] [--host 127.0.0.1] [--runs DIR]   dashboard + JSON API\n"
                + "  proof                                                    Forge reuse proof example\n"
                + "  import   [--deck FILE|-] [--name NAME] [--commander NAME] [--allow-missing] [--to DIR]\n"
                + "                                                           decklist -> Forge's Commander decks (playtest in Forge)\n"
                + "  check    --deck FILE [--commander NAME]                  resolve a decklist against Forge\n"
                + "  goldfish --deck FILE [--trials 100] [--seed 1] [--opponents 3] [--switch 1,5] [--checkpoints 1,3,5,10,20]\n"
                + "           [--objectives damage,mana,cards,interaction,board] [--threads N] [--align-to RUN_DIR] [--out DIR]\n"
                + "  compare  --a RUN_DIR --b RUN_DIR [--out diff.csv]\n"
                + "  pods     --deck FILE [--trials 100] [--opponents 2|3] [--config pod.json] [--out DIR]");
    }
}
