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
            case "speed": {
                // replays a fixed suite of recorded games; --baseline SPEED_JSON compares times and game logs
                ForgeRuntime.init();
                Path suite = path(opt.getOrDefault("suite", "bench/speed-suite.json"));
                Path out = path(opt.getOrDefault("out", "runs/speed-" + System.currentTimeMillis()));
                int threads = Integer.parseInt(opt.getOrDefault("threads", "4"));
                SpeedBench.Result r = SpeedBench.run(suite, out, threads, opt.get("only"));
                SpeedBench.Result base = opt.containsKey("baseline")
                        ? Json.read(runFile(opt.get("baseline"), "speed.json"), SpeedBench.Result.class) : null;
                if (base != null) {
                    base.suite = opt.get("baseline");
                    base.dir = runFile(opt.get("baseline"), "speed.json").getParent();
                }
                String rep = SpeedBench.report(r, base);
                Files.writeString(out.resolve("speed.txt"), rep);
                System.out.print(rep);
                System.out.println("Results in " + out);
                System.exit(0);
                break;
            }
            case "scale": {
                // board-size scaling: --sizes 10,50,100,250,500,1000 --seconds 1 [--ops TEXT,... (operations whose name contains one)] [--board bears|tokens|mixed|pumps|triggers|lure] [--config tournament config] [--out DIR]
                ForgeRuntime.init();
                TournamentConfig cfg = Json.read(path(opt.getOrDefault("config", "bench/tournament-ghave.json")),
                        TournamentConfig.class);
                int[] sizes = Arrays.stream(opt.getOrDefault("sizes", "10,50,100,250,500,1000").split(",")).mapToInt(Integer::parseInt).toArray();
                List<ScaleBench.Row> rows = ScaleBench.run(cfg, sizes, Double.parseDouble(opt.getOrDefault("seconds", "1")), opt.get("ops"),
                        opt.getOrDefault("board", "bears"));
                String rep = ScaleBench.report(rows, opt.getOrDefault("board", "bears"));
                System.out.print(rep);
                if (opt.containsKey("out")) {
                    Path out = path(opt.get("out"));
                    Files.createDirectories(out);
                    Json.write(out.resolve("scale.json"), rows);
                    Files.writeString(out.resolve("scale.txt"), rep);
                }
                break;
            }
            case "speed-compare": {
                // compares two finished speed runs: --a BASELINE_RUN --b RUN
                SpeedBench.Result a = Json.read(runFile(opt.get("a"), "speed.json"), SpeedBench.Result.class);
                SpeedBench.Result b = Json.read(runFile(opt.get("b"), "speed.json"), SpeedBench.Result.class);
                a.suite = opt.get("a");
                a.dir = runFile(opt.get("a"), "speed.json").getParent();
                b.dir = runFile(opt.get("b"), "speed.json").getParent();
                System.out.print(SpeedBench.report(b, a));
                break;
            }
            case "tournament": {
                // Decks: --precons all | <count> | comma-separated title filters; --lists dir-or-file(s) (comma-separated)
                ForgeRuntime.init();
                Path out = path(opt.getOrDefault("out", "runs/tournament-" + System.currentTimeMillis()));
                TournamentRunner.TournamentResult resume = null;
                TournamentConfig cfg;
                if (opt.containsKey("resume")) {
                    resume = Json.read(runFile(opt.get("resume")), TournamentRunner.TournamentResult.class);
                    cfg = resume.config;
                    if (!opt.containsKey("out")) out = runFile(opt.get("resume")).getParent();
                } else {
                    cfg = opt.containsKey("config") ? Json.read(path(opt.get("config")), TournamentConfig.class) : new TournamentConfig();
                }
                if (opt.containsKey("seed")) cfg.baseSeed = Long.parseLong(opt.get("seed"));
                if (opt.containsKey("pods")) cfg.maxQualificationPods = Integer.parseInt(opt.get("pods"));
                if (opt.containsKey("playoff-games")) cfg.playoffGames = Integer.parseInt(opt.get("playoff-games"));
                if (opt.containsKey("threads")) cfg.threads = Integer.parseInt(opt.get("threads"));
                limitOptions(opt, cfg);
                if (opt.containsKey("no-flagged")) cfg.aiPlaysFlaggedCards = false;
                if (opt.containsKey("precons")) {
                    String sel = opt.get("precons");
                    List<java.io.File> pool = PodRunner.pool(null);
                    if (sel.matches("\\d+")) {
                        // a seeded draw of that many precons
                        List<java.io.File> l = new ArrayList<>(pool);
                        Collections.shuffle(l, new Random(cfg.baseSeed));
                        pool = l.subList(0, Math.min(Integer.parseInt(sel), l.size()));
                        pool.sort(Comparator.comparing(java.io.File::getName));
                    } else if (!sel.equals("all")) {
                        pool = PodRunner.pool(List.of(sel.split(",")));
                    }
                    for (java.io.File f : pool) cfg.entrants.add(TournamentConfig.Entry.precon(f.getName().replace(".dck", "")));
                }
                if (opt.containsKey("lists")) {
                    for (String s : opt.get("lists").split(",")) {
                        Path p = path(s);
                        List<Path> files = new ArrayList<>();
                        if (Files.isDirectory(p)) {
                            try (var st = Files.list(p)) { st.filter(f -> f.toString().endsWith(".txt")).sorted().forEach(files::add); }
                        } else {
                            files.add(p);
                        }
                        for (Path f : files) cfg.entrants.add(TournamentConfig.Entry.list(deckName(f.toString()), Files.readString(f, StandardCharsets.UTF_8)));
                    }
                }
                Files.createDirectories(out);
                TournamentRunner.TournamentResult r = new TournamentRunner.TournamentResult();
                r.id = out.getFileName().toString();
                r.created = java.time.Instant.now().toString();
                final Path dir = out;
                final long[] lastSave = {0};
                TournamentRunner.run(cfg, out, r, resume, p -> {
                    synchronized (p) {
                        System.err.printf("[%d/%d] %s%n", p.progress.done, p.progress.total, p.progress.current);
                        if (System.currentTimeMillis() - lastSave[0] > 60_000) {
                            lastSave[0] = System.currentTimeMillis();
                            try { Json.write(dir.resolve("result.json"), p); } catch (java.io.IOException e) { System.err.println("save failed: " + e); }
                        }
                    }
                });
                Json.write(out.resolve("result.json"), r);
                Files.writeString(out.resolve("standings.csv"), TournamentReport.standingsCsv(r));
                Files.writeString(out.resolve("games.csv"), TournamentReport.gamesCsv(r));
                String report = TournamentReport.text(r);
                Files.writeString(out.resolve("report.txt"), report);
                System.out.println(report);
                System.out.println("Wrote " + out.toAbsolutePath());
                break;
            }
            case "match": {
                quietlyInitForge();
                Path out = path(opt.getOrDefault("out", "runs/match-" + System.currentTimeMillis()));
                TournamentConfig cfg = new TournamentConfig();
                if (opt.containsKey("seed")) cfg.baseSeed = Long.parseLong(opt.get("seed"));
                if (opt.containsKey("profile")) cfg.aiProfile = opt.get("profile");
                cfg.aiSearch = opt.containsKey("default-mc");
                if (opt.containsKey("mc-rollouts")) cfg.aiSearchRollouts = Integer.parseInt(opt.get("mc-rollouts"));
                cfg.aiSearchSelective = opt.containsKey("mc-selective");
                String heuristics = opt.getOrDefault("ai", "enhanced");
                if (heuristics.equals("stock")) {
                    cfg.stockHeuristics();
                } else if (!heuristics.equals("enhanced")) {
                    throw new IllegalArgumentException("--ai: enhanced or stock, not " + heuristics);
                }
                limitOptions(opt, cfg);
                java.util.Set<String> names = new java.util.HashSet<>();
                if (opt.containsKey("precons")) {
                    for (String title : opt.get("precons").split(",")) {
                        TournamentConfig.Entry e = TournamentConfig.Entry.precon(title.trim());
                        e.name = uniqueName(names, e.name);
                        cfg.entrants.add(e);
                    }
                }
                if (opt.containsKey("lists")) {
                    for (String s : opt.get("lists").split(",")) {
                        TournamentConfig.Entry e = TournamentConfig.Entry.list(uniqueName(names, deckName(s)), Files.readString(path(s), StandardCharsets.UTF_8));
                        cfg.entrants.add(e);
                    }
                }
                if (opt.containsKey("mc")) {
                    String[] mc = opt.get("mc").split(",");
                    if (mc.length != cfg.entrants.size()) {
                        throw new IllegalArgumentException("--mc needs one of on/off/default per deck, in deck order");
                    }
                    for (int i = 0; i < mc.length; i++) {
                        cfg.entrants.get(i).aiSearch = switch (mc[i].trim()) {
                            case "on" -> Boolean.TRUE;
                            case "off" -> Boolean.FALSE;
                            case "default" -> null;
                            default -> throw new IllegalArgumentException("--mc: on, off or default, not " + mc[i]);
                        };
                    }
                }
                if (opt.containsKey("first")) {
                    Collections.rotate(cfg.entrants, -Integer.parseInt(opt.get("first")));
                }
                forge.ai.simulation.FlatMonteCarloStats.reset();
                int rolloutsBefore = forge.ai.simulation.FlatMonteCarloPicker.getTotalRollouts();
                TournamentRunner.GameRecord rec = TournamentRunner.quickMatch(cfg, out, null);
                StringBuilder sb = new StringBuilder();
                for (int s = 0; s < cfg.entrants.size(); s++) {
                    TournamentConfig.Entry e = cfg.entrants.get(s);
                    double[] d = rec.playerDecisions == null ? null : rec.playerDecisions.get(e.name);
                    sb.append(String.format("seat %d: %s  Monte Carlo %s%s%s%s%n", s + 1, e.name, e.usesSearch(cfg.aiSearch) ? "on" : "off",
                            rec.monteCarlo == null ? "" : " (controller: " + (rec.monteCarlo[s] ? "on" : "off") + ")",
                            rec.placement == null ? "" : String.format("  place %.1f", rec.placement[s]),
                            d == null ? "" : String.format("  decisions %d, %.1f s (spells, attacks, blocks)", (long) d[0], d[1] / 1000)));
                }
                sb.append(String.format("end: %s%s  winner: %s  game turns: %d  time: %.1f s  seed: %d%n", rec.end,
                        rec.note == null ? "" : " (" + rec.note + ")", rec.winner == null ? "-" : cfg.entrants.get(rec.winner).name,
                        rec.gameTurns, rec.millis / 1000.0, rec.seed));
                sb.append("heuristics: ").append(heuristics).append('\n');
                sb.append("Monte Carlo budget: ").append(cfg.aiSearchRollouts > 0 ? cfg.aiSearchRollouts + " rollouts a decision (counted)" : "wall clock")
                        .append(cfg.aiSearchSelective ? ", selective" : "").append('\n');
                sb.append("rollouts: ").append(forge.ai.simulation.FlatMonteCarloPicker.getTotalRollouts() - rolloutsBefore).append('\n');
                String stats = forge.ai.simulation.FlatMonteCarloStats.summary();
                sb.append(stats).append(stats.endsWith("\n") ? "" : "\n");
                Files.writeString(out.resolve("summary.txt"), sb.toString());
                System.out.print(sb);
                System.out.println("Wrote " + out.toAbsolutePath());
                break;
            }
            default:
                usage();
        }
        System.exit(0);
    }

    /** --rounds, --timeout-min, --max-permanents and --max-actions; 0 switches each off. */
    static void limitOptions(Map<String, String> opt, TournamentConfig cfg) {
        if (opt.containsKey("rounds")) cfg.maxRounds = Integer.parseInt(opt.get("rounds"));
        if (opt.containsKey("timeout-min")) cfg.gameTimeoutSeconds = Integer.parseInt(opt.get("timeout-min")) * 60;
        if (opt.containsKey("max-permanents")) cfg.maxPermanents = Integer.parseInt(opt.get("max-permanents"));
        if (opt.containsKey("max-actions")) cfg.maxActionsPerTurn = Integer.parseInt(opt.get("max-actions"));
        cfg.validateLimits();
    }

    /** The name, or "name (2)", "name (3)"... when the deck is already in (a mirror match). */
    static String uniqueName(java.util.Set<String> names, String name) {
        String n = name;
        for (int k = 2; !names.add(n); k++) {
            n = name + " (" + k + ")";
        }
        return n;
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
        return runFile(p, "result.json");
    }

    static Path runFile(String p, String name) {
        Path f = path(p);
        return Files.isDirectory(f) ? f.resolve(name) : f;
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
                + "  proof                                                    Forge reuse proof example\n"
                + "  import   [--deck FILE|-] [--name NAME] [--commander NAME] [--allow-missing] [--to DIR]\n"
                + "                                                           decklist -> Forge's Commander decks (playtest in Forge)\n"
                + "  check    --deck FILE [--commander NAME]                  resolve a decklist against Forge\n"
                + "  goldfish --deck FILE [--trials 100] [--seed 1] [--opponents 3] [--switch 1,5] [--checkpoints 1,3,5,10,20]\n"
                + "           [--objectives damage,mana,cards,interaction,board] [--threads N] [--align-to RUN_DIR] [--out DIR]\n"
                + "  compare  --a RUN_DIR --b RUN_DIR [--out diff.csv]\n"
                + "  pods     --deck FILE [--trials 100] [--opponents 2|3] [--config pod.json] [--out DIR]\n"
                + "  tournament --precons all|N|filter,... [--lists DIR|FILE,...] [--pods 1820] [--playoff-games 4] [--seed 1]\n"
                + "           [--threads N] [--rounds 25] [--config tournament.json] [--out DIR] [--resume RUN_DIR]\n"
                + "           [--timeout-min 30] [--max-permanents 1000] [--max-actions 500]   (0 switches a limit off)\n"
                + "  match    --precons TITLE,TITLE[,...] [--lists FILE,...] [--mc on|off|default,...] [--default-mc] [--first SEAT] [--ai enhanced|stock]\n"
                + "           [--mc-rollouts N] [--mc-selective]   (Monte Carlo: N rollouts a decision instead of time, so the game replays; selective prototype)\n"
                + "           [--seed 1] [--profile Default] [--rounds 25] [--timeout-min 30] [--max-permanents 1000] [--max-actions 500] [--out DIR]\n"
                + "                                                           one 2-4 player game; a title given twice is a mirror\n"
                + "  speed    [--suite bench/speed-suite.json] [--threads 4] [--only LABEL,...] [--baseline RUN_DIR] [--out DIR]\n"
                + "                                                           replay fixed games; time them and check they play the same\n"
                + "  speed-compare --a BASELINE_RUN --b RUN                   compare two speed runs (times, identical game logs)\n"
                + "  scale    [--sizes 10,50,...,1000] [--seconds 1] [--ops TEXT,...] [--board bears|tokens|mixed|pumps|triggers|lure] [--out DIR]  time rules and AI operations by board size");
    }
}
