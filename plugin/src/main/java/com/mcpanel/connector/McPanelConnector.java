package com.mcpanel.connector;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * MC-Panel-Connector — plugin Paper qui expose une API HTTP locale (port configurable),
 * protégée par une clé API (Bearer). Appairage de l'appli via la commande /code.
 * Aucune donnée ne quitte le serveur du client : l'appli parle directement à ce plugin.
 */
public class McPanelConnector extends JavaPlugin implements Listener {

    private final Gson gson = new Gson();
    private HttpServer http;
    private String apiKey;
    private int port = 25576;
    private String bind = "0.0.0.0";
    private String pairServer = "";
    private String publicHost = "";
    private String startCmd = "";
    private long startTime;
    private long installedAt;

    private final Deque<String> logBuf = new ConcurrentLinkedDeque<>();
    private final Deque<String> eventBuf = new ConcurrentLinkedDeque<>();
    private final Map<String, Auto> autos = new ConcurrentHashMap<>();
    private final java.util.Set<String> lastDailyRun = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private int cmdCount = 0;
    private int totalDeaths = 0;
    private int recordPlayers = 0;
    private final Map<String, Integer> killerCounts = new HashMap<>();

    private Path dataDir;
    private Path statsFile;
    private Path autosDir;

    /* ---------------- cycle de vie ---------------- */

    @Override
    public void onEnable() {
        try { saveDefaultConfig(); } catch (Exception ignored) {} // config.yml embarqué dans le jar
        dataDir = getDataFolder().toPath();
        statsFile = dataDir.resolve("stats.json");
        autosDir = dataDir.resolve("autos");
        try { Files.createDirectories(dataDir); Files.createDirectories(autosDir); Files.createDirectories(dataDir.resolve("..").resolve("backups")); } catch (Exception ignored) {}

        port = getConfig().getInt("port", 25576);
        bind = getConfig().getString("bind", "0.0.0.0");
        pairServer = getConfig().getString("pair-server", "http://62.220.136.19:8787");
        startCmd = getConfig().getString("start-cmd", "");
        publicHost = getConfig().getString("public-host", "");
        if (publicHost.isEmpty()) publicHost = Bukkit.getIp();
        if (publicHost.isEmpty() || publicHost.equals("0.0.0.0")) {
            publicHost = "127.0.0.1";
            getLogger().warning("public-host est vide dans config.yml -> les codes /code contiendront 127.0.0.1 (injoignable depuis un autre PC). Mets public-host: \"TON_IP_PUBLIQUE\" puis redémarre.");
        }

        apiKey = getConfig().getString("api-key", "");
        if (apiKey.isEmpty() || apiKey.equals("CHANGE_ME")) {
            apiKey = randomToken(40);
            getConfig().set("api-key", apiKey);
            saveConfig();
            getLogger().warning("Clé API générée automatiquement (dans plugins/McPanelConnector/config.yml). Ne la partage pas.");
        }

        startTime = System.currentTimeMillis();
        loadStats();

        // tampon de logs (console comprise)
        Handler h = new Handler() {
            @Override public void publish(LogRecord r) {
                if (r.getLevel().intValue() < Level.INFO.intValue()) return;
                push(logBuf, System.currentTimeMillis() + " " + r.getMessage());
            }
            @Override public void flush() {}
            @Override public void close() {}
        };
        Logger root = Bukkit.getLogger();
        root.addHandler(h);
        Logger.getLogger("").addHandler(h);

        Bukkit.getPluginManager().registerEvents(this, this);

        // restaurer les automatisations
        File[] files = autosDir.toFile().listFiles((d, n) -> n.endsWith(".json"));
        if (files != null) for (File f : files) {
            try {
                JsonObject def = JsonParser.parseString(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
                Auto a = new Auto();
                a.id = f.getName().replace(".json", "");
                a.def = def;
                autos.put(a.id, a);
                if (def.has("enabled") && def.get("enabled").getAsBoolean()) scheduleAuto(a);
            } catch (Exception e) { getLogger().warning("auto " + f.getName() + " illisible: " + e.getMessage()); }
        }

        startHttp();
        push(eventBuf, System.currentTimeMillis() + " EVENT plugin MC-Panel-Connector démarré (port " + port + ")");
        getLogger().info("MC-Panel-Connector prêt sur le port " + port + " — faites /code pour appairer l'appli.");
    }

    @Override
    public void onDisable() {
        if (http != null) http.stop(0);
        for (Auto a : autos.values()) if (a.task != null) a.task.cancel();
        saveStats();
    }

    /* ---------------- HTTP ---------------- */

    private void startHttp() {
        try {
            http = HttpServer.create(new InetSocketAddress(bind, port), 0);
            http.createContext("/api/", this::handleApi);
            http.setExecutor(Executors.newCachedThreadPool());
            http.start();
        } catch (Exception e) {
            getLogger().severe("Impossible d'ouvrir le port " + port + " : " + e.getMessage() + " (vérifiez le pare-feu : ufw allow " + port + "/tcp)");
        }
    }

    private boolean handleApi(HttpExchange ex) {
        try {
            addCors(ex);
            if (ex.getRequestMethod().equalsIgnoreCase("OPTIONS")) { ex.sendResponseHeaders(204, -1); ex.close(); return true; }
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth == null || !auth.equals("Bearer " + apiKey)) { sendJson(ex, 401, err("clé API invalide")); return false; }
            String path = ex.getRequestURI().getPath();
            String query = ex.getRequestURI().getRawQuery();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonObject req = body.isEmpty() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject();

            if (path.equals("/api/ping")) return sendJson(ex, 200, sync(() -> {
                JsonObject o = ok();
                o.addProperty("name", Bukkit.getServer().getName());
                o.addProperty("version", Bukkit.getVersion());
                o.addProperty("motd", Bukkit.getMotd());
                return o;
            }));
            if (path.equals("/api/status")) return sendJson(ex, 200, statusJson());
            if (path.equals("/api/logs")) return sendJson(ex, 200, logsJson(intQuery(query, "n", 200)));
            if (path.equals("/api/events")) return sendJson(ex, 200, eventsJson(intQuery(query, "n", 100)));
            if (path.equals("/api/command") && isPost(ex)) {
                String cmd = req.has("cmd") ? req.get("cmd").getAsString() : "";
                if (cmd.isEmpty() || cmd.length() > 500) return sendJson(ex, 400, err("cmd invalide"));
                return sendJson(ex, 200, sync(() -> {
                    cmdCount++; saveStatsAsync();
                    push(eventBuf, System.currentTimeMillis() + " CMD " + cmd);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    return ok();
                }));
            }
            if (path.equals("/api/players")) return sendJson(ex, 200, playersJson());
            if (path.equals("/api/bans")) return sendJson(ex, 200, sync(() -> {
                JsonObject o = ok();
                JsonArray arr = new JsonArray();
                for (org.bukkit.BanEntry e : Bukkit.getBanList(BanList.Type.NAME).getBanEntries()) {
                    JsonObject b = new JsonObject();
                    b.addProperty("name", e.getTarget());
                    b.addProperty("reason", e.getReason() == null ? "" : e.getReason());
                    b.addProperty("source", e.getSource() == null ? "" : e.getSource());
                    arr.add(b);
                }
                o.add("bans", arr);
                return o;
            }));
            if (path.equals("/api/whitelist")) return sendJson(ex, 200, sync(() -> {
                JsonObject o = ok();
                o.addProperty("enabled", Bukkit.hasWhitelist());
                JsonArray arr = new JsonArray();
                for (org.bukkit.OfflinePlayer p : Bukkit.getWhitelistedPlayers()) {
                    arr.add(p.getName() == null ? "?" : p.getName());
                }
                o.add("whitelisted", arr);
                return o;
            }));
            if (path.equals("/api/player") && isPost(ex)) return sendJson(ex, 200, playerAction(req));
            if (path.equals("/api/stats")) return sendJson(ex, 200, statsJson());
            if (path.equals("/api/search")) {
                String q = "";
                if (query != null) for (String prm : query.split("&")) {
                    String[] kv = prm.split("=", 2);
                    if (kv[0].equals("q") && kv.length == 2) {
                        try { q = java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8).toLowerCase(); } catch (Exception ignored) {}
                    }
                }
                final String qq = q;
                return sendJson(ex, 200, sync(() -> {
                    java.util.Set<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    // usercache.json : tous les joueurs connus du serveur
                    try {
                        File uc = new File(getServer().getWorldContainer().getParentFile(), "usercache.json");
                        if (uc.isFile()) {
                            com.google.gson.JsonArray arr = JsonParser.parseString(new String(Files.readAllBytes(uc.toPath()), StandardCharsets.UTF_8)).getAsJsonArray();
                            for (com.google.gson.JsonElement e : arr) {
                                if (e.isJsonObject() && e.getAsJsonObject().has("name")) {
                                    String n = e.getAsJsonObject().get("name").getAsString();
                                    if (n.length() >= 2 && n.length() <= 16 && (qq.isEmpty() || n.toLowerCase().contains(qq))) names.add(n);
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                    // connexions recentes dans le tampon de logs
                    for (String l : logBuf) {
                        int i = l.indexOf(" joined the game");
                        if (i > 0) {
                            String before = l.substring(0, i);
                            int sp = before.lastIndexOf(' ');
                            String n = sp >= 0 ? before.substring(sp + 1) : before;
                            if (n.length() >= 2 && n.length() <= 16 && (qq.isEmpty() || n.toLowerCase().contains(qq))) names.add(n);
                        }
                    }
                    JsonObject o = ok();
                    JsonArray arr = new JsonArray();
                    int cnt = 0;
                    for (String n : names) { arr.add(n); if (++cnt >= 200) break; }
                    o.add("names", arr);
                    o.addProperty("count", names.size());
                    return o;
                }));
            }
            if (path.equals("/api/plugins")) return sendJson(ex, 200, sync(() -> {
                JsonObject o = ok();
                JsonArray arr = new JsonArray();
                File pdir = pluginsDir();
                File[] fs = pdir.listFiles((d, n) -> n.endsWith(".jar"));
                getLogger().info("/api/plugins dir=" + pdir.getAbsolutePath() + " jars=" + (fs == null ? -1 : fs.length));
                if (fs != null) for (File f : fs) {
                    JsonObject p = new JsonObject();
                    p.addProperty("file", f.getName());
                    org.bukkit.plugin.Plugin pl = null;
                    {
                        String base = f.getName().replace(".jar", "");
                        pl = Bukkit.getPluginManager().getPlugin(base);
                        if (pl == null) {
                            String bn = base.toLowerCase().replace("-", "").replace("_", "");
                            String best = null;
                            for (org.bukkit.plugin.Plugin q : Bukkit.getPluginManager().getPlugins()) {
                                String qn = q.getName().toLowerCase().replace("-", "").replace("_", "");
                                if (qn.equals(bn) || bn.startsWith(qn) || qn.startsWith(bn)) {
                                    if (best == null || qn.length() > best.length()) best = qn;
                                }
                            }
                            if (best != null) for (org.bukkit.plugin.Plugin q : Bukkit.getPluginManager().getPlugins()) {
                                String qn = q.getName().toLowerCase().replace("-", "").replace("_", "");
                                if (qn.equals(best)) { pl = q; break; }
                            }
                        }
                    }
                    p.addProperty("loaded", pl != null && pl.isEnabled());
                    p.addProperty("name", pl != null ? pl.getName() : f.getName());
                    p.addProperty("version", pl != null ? pl.getDescription().getVersion() : "");
                    arr.add(p);
                }
                o.add("plugins", arr);
                return o;
            }));
            if (path.equals("/api/plugins/install") && isPost(ex)) {
                String url = req.has("url") ? req.get("url").getAsString() : "";
                String fileName = req.has("fileName") ? req.get("fileName").getAsString() : "";
                if (!url.startsWith("https://") || !fileName.matches("[A-Za-z0-9._-]+\\.jar")) return sendJson(ex, 400, err("url/fileName invalide"));
                return sendJson(ex, 200, installPlugin(url, fileName));
            }
            if (path.equals("/api/plugins/delete") && isPost(ex)) {
                String fileName = req.has("fileName") ? req.get("fileName").getAsString() : "";
                if (!fileName.matches("[A-Za-z0-9._-]+\\.jar") || fileName.equals("McPanelConnector.jar")) return sendJson(ex, 400, err("fileName invalide"));
                return sendJson(ex, 200, sync(() -> {
                    File f = new File(pluginsDir(), fileName);
                    boolean existed = f.exists();
                    if (existed) f.delete();
                    JsonObject o = ok();
                    o.addProperty("deleted", existed);
                    return o;
                }));
            }
            if (path.equals("/api/control") && isPost(ex)) {
                String action = req.has("action") ? req.get("action").getAsString() : "";
                return sendJson(ex, 200, sync(() -> {
                    switch (action) {
                        case "save": Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all"); return ok();
                        case "stop": Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "stop"); return ok();
                        case "start": return controlStart(false);
                        case "restart": return controlStart(true);
                        default: return err("action inconnue (save|stop|start|restart)");
                    }
                }));
            }
            if (path.equals("/api/auto/list")) return sendJson(ex, 200, autoListJson());
            if (path.equals("/api/auto/save") && isPost(ex)) {
                String id = req.has("id") ? req.get("id").getAsString() : "";
                if (!id.matches("[a-z0-9]{3,40}")) return sendJson(ex, 400, err("id invalide"));
                return sendJson(ex, 200, autoSave(id, req));
            }
            if (path.equals("/api/auto/delete") && isPost(ex)) {
                String id = req.has("id") ? req.get("id").getAsString() : "";
                return sendJson(ex, 200, autoDelete(id));
            }
            if (path.equals("/api/auto/run") && isPost(ex)) {
                String id = req.has("id") ? req.get("id").getAsString() : "";
                return sendJson(ex, 200, autoRun(id));
            }
            if (path.equals("/api/auto/log")) {
                String id = query != null && query.contains("id=") ? query.replace("id=", "") : "";
                return sendJson(ex, 200, autoLog(id, intQuery(query, "n", 200)));
            }
            sendJson(ex, 404, err("route inconnue"));
        } catch (Exception e) {
            try { sendJson(ex, 500, err("erreur: " + e.getMessage())); } catch (Exception ignored) {}
        }
        return false;
    }

    /* ---------------- JSON helpers ---------------- */

    private JsonObject ok() { JsonObject o = new JsonObject(); o.addProperty("ok", true); return o; }
    private JsonObject err(String m) { JsonObject o = new JsonObject(); o.addProperty("ok", false); o.addProperty("error", m); return o; }
    private boolean sendJson(HttpExchange ex, int code, JsonObject o) throws java.io.IOException {
        byte[] b = gson.toJson(o).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        ex.close();
        return true;
    }
    private void addCors(HttpExchange ex) {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Authorization, Content-Type");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    }
    private boolean isPost(HttpExchange ex) { return ex.getRequestMethod().equalsIgnoreCase("POST"); }
    private int intQuery(String q, String k, int def) {
        if (q == null) return def;
        for (String p : q.split("&")) { String[] kv = p.split("=", 2); if (kv[0].equals(k)) try { return Integer.parseInt(kv[1]); } catch (Exception ignored) {} }
        return def;
    }
    private <T> T sync(Callable<T> c) throws Exception { return Bukkit.getScheduler().callSyncMethod(this, c).get(); }
    private static void push(Deque<String> buf, String line) {
        buf.addLast(line);
        while (buf.size() > 800) buf.pollFirst();
    }
    private static String randomToken(int n) {
        String a = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        java.security.SecureRandom r = new java.security.SecureRandom();
        for (int i = 0; i < n; i++) sb.append(a.charAt(r.nextInt(a.length())));
        return sb.toString();
    }
    private static String randomCode() {
        String a = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder();
        java.security.SecureRandom r = new java.security.SecureRandom();
        for (int i = 0; i < 6; i++) sb.append(a.charAt(r.nextInt(a.length())));
        return sb.toString();
    }

    /* ---------------- données ---------------- */

    private JsonObject statusJson() {
        try {
            return sync(() -> {
                JsonObject o = ok();
                o.addProperty("online", true);
                o.addProperty("name", Bukkit.getServer().getName());
                o.addProperty("version", Bukkit.getBukkitVersion());
                o.addProperty("motd", Bukkit.getMotd());
                o.addProperty("players", Bukkit.getOnlinePlayers().size());
                o.addProperty("maxPlayers", Bukkit.getMaxPlayers());
                try {
                    double[] tps = null;
                    try {
                        // Paper : Bukkit.getTPS() statique
                        tps = (double[]) org.bukkit.Bukkit.class.getMethod("getTPS").invoke(null);
                    } catch (Throwable t1) {
                        // Spigot : Server.Spigot().getTPS() (n'existe plus dans l'API Paper recente -> réflexion)
                        Object sp = Bukkit.getServer().spigot();
                        tps = (double[]) sp.getClass().getMethod("getTPS").invoke(sp);
                    }
                    if (tps != null && tps.length > 0) o.addProperty("tps", tps[0]);
                } catch (Throwable ignored) {}
                try { o.addProperty("mspt", Bukkit.getAverageTickTime()); } catch (Throwable ignored) {} // Paper uniquement
                o.addProperty("uptimeSec", (System.currentTimeMillis() - startTime) / 1000);
                try {
                    com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
                    double cpu = os.getProcessCpuLoad();
                    o.addProperty("cpu", cpu < 0 ? 0 : Math.round(cpu * 1000) / 10.0);
                } catch (Throwable ignored) { o.addProperty("cpu", 0); }
                Runtime rt = Runtime.getRuntime();
                o.addProperty("ramUsed", rt.totalMemory() - rt.freeMemory());
                o.addProperty("ramMax", rt.maxMemory());
                File root = getServer().getWorldContainer();
                o.addProperty("diskFree", root.getUsableSpace());
                o.addProperty("diskTotal", root.getTotalSpace());
                JsonArray pl = new JsonArray();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    JsonObject pj = new JsonObject();
                    pj.addProperty("name", p.getName());
                    pj.addProperty("ping", p.getPing());
                    pj.addProperty("op", p.isOp());
                    pj.addProperty("gm", p.getGameMode().name());
                    pl.add(pj);
                }
                o.add("list", pl);
                return o;
            });
        } catch (Exception e) { return err("status: " + e.getMessage()); }
    }

    private JsonObject logsJson(int n) {
        JsonObject o = ok();
        JsonArray arr = new JsonArray();
        List<String> all = new ArrayList<>(logBuf);
        for (int i = Math.max(0, all.size() - n); i < all.size(); i++) arr.add(all.get(i));
        o.add("lines", arr);
        return o;
    }

    private JsonObject eventsJson(int n) {
        JsonObject o = ok();
        JsonArray arr = new JsonArray();
        List<String> all = new ArrayList<>(eventBuf);
        for (int i = Math.max(0, all.size() - n); i < all.size(); i++) arr.add(all.get(i));
        o.add("events", arr);
        return o;
    }

    private JsonObject playersJson() {
        try {
            return sync(() -> {
                JsonObject o = ok();
                JsonArray arr = new JsonArray();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    JsonObject pj = new JsonObject();
                    pj.addProperty("name", p.getName());
                    pj.addProperty("ping", p.getPing());
                    pj.addProperty("op", p.isOp());
                    pj.addProperty("gm", p.getGameMode().name());
                    pj.addProperty("banned", Bukkit.getBanList(BanList.Type.NAME).isBanned(p.getName()));
                    pj.addProperty("whitelisted", p.isWhitelisted());
                    arr.add(pj);
                }
                o.add("players", arr);
                return o;
            });
        } catch (Exception e) { return err("players: " + e.getMessage()); }
    }

    private JsonObject playerAction(JsonObject req) {
        try {
            return sync(() -> {
                String name = req.has("name") ? req.get("name").getAsString() : "";
                String action = req.has("action") ? req.get("action").getAsString() : "";
                String arg = req.has("arg") ? req.get("arg").getAsString() : "";
                if (name.isEmpty() || name.length() > 32) return err("name invalide");
                Player p = Bukkit.getPlayerExact(name);
                switch (action) {
                    case "kick":
                        if (p != null) p.kickPlayer(arg.isEmpty() ? "Kick par MC Panel" : arg);
                        else return err("joueur hors ligne");
                        break;
                    case "ban": {
                        Bukkit.getBanList(BanList.Type.NAME).addBan(name, arg.isEmpty() ? "Ban par MC Panel" : arg, null, "MC Panel");
                        if (p != null) p.kickPlayer("Banni");
                        break;
                    }
                    case "unban":
                        Bukkit.getBanList(BanList.Type.NAME).pardon(name);
                        break;
                    case "op": case "deop": {
                        OfflinePlayer op = Bukkit.getOfflinePlayer(name);
                        op.setOp(action.equals("op"));
                        if (p != null) p.setOp(action.equals("op"));
                        break;
                    }
                    case "gamemode": {
                        if (p == null) return err("joueur hors ligne");
                        try { p.setGameMode(GameMode.valueOf(arg.toUpperCase())); } catch (Exception e) { return err("gamemode invalide"); }
                        break;
                    }
                    case "tell": {
                        if (p == null) return err("joueur hors ligne");
                        p.sendMessage("[MC Panel] " + arg);
                        break;
                    }
                    case "whitelist_add": Bukkit.getOfflinePlayer(name).setWhitelisted(true); break;
                    case "whitelist_remove": Bukkit.getOfflinePlayer(name).setWhitelisted(false); break;
                    default: return err("action inconnue");
                }
                push(eventBuf, System.currentTimeMillis() + " PLAYER " + action + " " + name + (arg.isEmpty() ? "" : " " + arg));
                return ok();
            });
        } catch (Exception e) { return err("player: " + e.getMessage()); }
    }

    private JsonObject statsJson() {
        try {
            return sync(() -> {
                JsonObject o = ok();
                o.addProperty("uptimeSec", (System.currentTimeMillis() - startTime) / 1000);
                o.addProperty("installedAt", installedAt);
                o.addProperty("playersOnline", Bukkit.getOnlinePlayers().size());
                o.addProperty("recordPlayers", recordPlayers);
                o.addProperty("consoleCmds", cmdCount);
                o.addProperty("deaths", totalDeaths);
                String top = "";
                int topN = 0;
                for (Map.Entry<String, Integer> e : killerCounts.entrySet()) if (e.getValue() > topN) { topN = e.getValue(); top = e.getKey(); }
                o.addProperty("topKiller", top);
                o.addProperty("topKillerCount", topN);
                // monde
                long worldBytes = 0; int regions = 0;
                File wc = getServer().getWorldContainer();
                for (String w : new String[]{"world", "world_nether", "world_the_end"}) {
                    File dir = new File(wc, w);
                    if (!dir.isDirectory()) continue;
                    try (var walk = Files.walk(dir.toPath())) {
                        worldBytes += walk.filter(Files::isRegularFile).mapToLong(f -> { try { return Files.size(f); } catch (Exception e) { return 0; } }).sum();
                    } catch (Exception ignored) {}
                    File reg = new File(dir, "region");
                    if (reg.isDirectory()) { File[] rs = reg.listFiles((d, n) -> n.endsWith(".mca")); if (rs != null) regions += rs.length; }
                }
                o.addProperty("worldBytes", worldBytes);
                o.addProperty("regions", regions);
                // temps de jeu total (statistique PLAY_ONE_MINUTE de tous les joueurs connus)
                long ticks = 0;
                try {
                    for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
                        try { ticks += op.getStatistic(Statistic.PLAY_ONE_MINUTE); } catch (Exception ignored) {}
                    }
                } catch (Exception ignored) {}
                o.addProperty("playTicks", ticks);
                return o;
            });
        } catch (Exception e) { return err("stats: " + e.getMessage()); }
    }

    private JsonObject installPlugin(String url, String fileName) {
        File pdir = pluginsDir();
        File out = new File(pdir, fileName);
        try {
            URL u = new URL(url);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "MC-Panel");
            try (InputStream in = c.getInputStream(); OutputStream os = Files.newOutputStream(out.toPath())) {
                byte[] buf = new byte[65536]; int n;
                long total = 0;
                while ((n = in.read(buf)) != -1) { os.write(buf, 0, n); total += n; }
                if (total < 1000) throw new java.io.IOException("fichier trop petit (" + total + " octets)");
            }
            final File f = out;
            sync(() -> { try { Bukkit.getPluginManager().loadPlugin(f); } catch (Exception e) { getLogger().warning("loadPlugin: " + e.getMessage()); } return null; });
            JsonObject o = ok();
            o.addProperty("file", fileName);
            push(eventBuf, System.currentTimeMillis() + " PLUGIN installé " + fileName);
            return o;
        } catch (Exception e) {
            try { out.delete(); } catch (Exception ignored) {}
            return err("install: " + e.getMessage());
        }
    }

    /* ---------------- automatisations (côté plugin) ---------------- */

    private static class Auto {
        String id;
        JsonObject def;
        BukkitTask task;
    }

    private JsonObject autoListJson() {
        JsonObject o = ok();
        JsonArray arr = new JsonArray();
        for (Auto a : autos.values()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", a.id);
            j.addProperty("name", a.def.has("name") ? a.def.get("name").getAsString() : a.id);
            j.addProperty("enabled", a.def.has("enabled") && a.def.get("enabled").getAsBoolean());
            arr.add(j);
        }
        o.add("autos", arr);
        return o;
    }

    private JsonObject autoSave(String id, JsonObject req) {
        try {
            Auto a = autos.get(id);
            if (a == null) { a = new Auto(); a.id = id; autos.put(id, a); }
            a.def = req;
            if (a.task != null) { a.task.cancel(); a.task = null; }
            Files.writeString(autosDir.resolve(id + ".json"), gson.toJson(req), StandardCharsets.UTF_8);
            boolean enabled = req.has("enabled") && req.get("enabled").getAsBoolean();
            if (enabled) scheduleAuto(a);
            autoLogLine(id, "EVENT sauvegardé (enabled=" + enabled + ")");
            JsonObject o = ok();
            o.addProperty("id", id);
            o.addProperty("enabled", enabled);
            return o;
        } catch (Exception e) { return err("auto/save: " + e.getMessage()); }
    }

    private JsonObject autoDelete(String id) {
        Auto a = autos.remove(id);
        if (a != null && a.task != null) a.task.cancel();
        try { Files.deleteIfExists(autosDir.resolve(id + ".json")); } catch (Exception ignored) {}
        try { Files.deleteIfExists(autosDir.resolve(id + ".log")); } catch (Exception ignored) {}
        return ok();
    }

    private JsonObject autoRun(String id) {
        Auto a = autos.get(id);
        if (a == null) return err("inconnu");
        runAutoTasks(a, true);
        return ok();
    }

    private JsonObject autoLog(String id, int n) {
        JsonObject o = ok();
        JsonArray arr = new JsonArray();
        try {
            Path f = autosDir.resolve(id + ".log");
            if (Files.exists(f)) {
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = Math.max(0, lines.size() - n); i < lines.size(); i++) arr.add(lines.get(i));
            }
        } catch (Exception ignored) {}
        o.add("lines", arr);
        return o;
    }

    private void autoLogLine(String id, String line) {
        try {
            Files.writeString(autosDir.resolve(id + ".log"),
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()) + " " + line + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {}
    }

    private void scheduleAuto(Auto a) {
        JsonArray tasks = a.def.has("tasks") ? a.def.getAsJsonArray("tasks") : new JsonArray();
        long every = 0;
        for (int i = 0; i < tasks.size(); i++) {
            JsonObject t = tasks.get(i).getAsJsonObject();
            if (t.has("everySec")) every = Math.max(every, t.get("everySec").getAsLong());
        }
        if (every <= 0) every = 60;
        final long period = every;
        a.task = Bukkit.getScheduler().runTaskTimer(this, () -> runAutoTasks(a, false), period * 20L, period * 20L);
    }

    private void runAutoTasks(Auto a, boolean manual) {
        JsonArray tasks = a.def.has("tasks") ? a.def.getAsJsonArray("tasks") : new JsonArray();
        for (int i = 0; i < tasks.size(); i++) {
            JsonObject t = tasks.get(i).getAsJsonObject();
            String type = t.has("type") ? t.get("type").getAsString() : "command";
            String cmd = t.has("cmd") ? t.get("cmd").getAsString() : "";
            try {
                if (type.equals("command") && !cmd.isEmpty()) {
                    if (manual || shouldRunNow(a, i, t)) {
                        autoLogLine(a.id, "CMD " + cmd);
                        Bukkit.getScheduler().runTask(this, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
                    }
                } else if (type.equals("backup")) {
                    if (manual || shouldRunNow(a, i, t)) {
                        autoLogLine(a.id, "BACKUP début");
                        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                            String res = doBackup();
                            autoLogLine(a.id, "BACKUP " + res);
                        });
                    }
                } else if (type.equals("start")) {
                    if (manual || shouldRunNow(a, i, t)) {
                        autoLogLine(a.id, "START via control");
                        controlStart(false);
                    }
                } else if (type.equals("restart")) {
                    if (manual || shouldRunNow(a, i, t)) {
                        autoLogLine(a.id, "RESTART (stop)");
                        Bukkit.getScheduler().runTask(this, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "stop"));
                    }
                } else if (type.equals("stop")) {
                    if (manual || shouldRunNow(a, i, t)) {
                        autoLogLine(a.id, "STOP via auto");
                        Bukkit.getScheduler().runTask(this, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "stop"));
                    }
                } else {
                    autoLogLine(a.id, "type de tache inconnu ignore: " + type);
                }
            } catch (Exception e) { autoLogLine(a.id, "ERR " + e.getMessage()); }
        }
    }

    private boolean shouldRunNow(Auto a, int idx, JsonObject t) {
        if (t.has("daily")) {
            String[] hm = t.get("daily").getAsString().split(":");
            java.util.Calendar c = java.util.Calendar.getInstance();
            if (c.get(java.util.Calendar.HOUR_OF_DAY) != Integer.parseInt(hm[0]) || c.get(java.util.Calendar.MINUTE) != Integer.parseInt(hm[1])) return false;
            if (t.has("days")) { // tr_weekday : liste de jours Calendar.DAY_OF_WEEK (1=dimanche .. 7=samedi)
                boolean dayOk = false;
                for (int i = 0; i < t.getAsJsonArray("days").size(); i++) {
                    if (t.getAsJsonArray("days").get(i).getAsInt() == c.get(java.util.Calendar.DAY_OF_WEEK)) { dayOk = true; break; }
                }
                if (!dayOk) return false;
            }
            // UNE SEULE fois par jour/heure (evite le double declenchement quand le tick chevauche la minute)
            String key = a.id + "#" + idx + "#" + new java.text.SimpleDateFormat("yyyy-MM-dd").format(c.getTime());
            if (lastDailyRun.contains(key)) return false;
            if (lastDailyRun.size() > 5000) lastDailyRun.clear();
            lastDailyRun.add(key);
            return true;
        }
        return true;
    }

    private String doBackup() {
        try {
            File wc = getServer().getWorldContainer();
            File bdir = new File(wc.getParentFile(), "backups");
            bdir.mkdirs();
            File out = new File(bdir, "backup-" + System.currentTimeMillis() + ".zip");
            try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(out.toPath()))) {
                for (String w : new String[]{"world", "world_nether", "world_the_end"}) {
                    File dir = new File(wc, w);
                    if (!dir.isDirectory()) continue;
                    try (var walk = Files.walk(dir.toPath())) {
                        for (Path f : (Iterable<Path>) walk::iterator) {
                            if (Files.isRegularFile(f)) {
                                z.putNextEntry(new ZipEntry(w + "/" + dir.toPath().relativize(f).toString().replace('\\', '/')));
                                Files.copy(f, z);
                                z.closeEntry();
                            }
                        }
                    }
                }
            }
            return "OK " + out.getName() + " (" + out.length() + " octets)";
        } catch (Exception e) { return "ECHEC " + e.getMessage(); }
    }

    /* ---------------- démarrage / redémarrage depuis le plugin (start-cmd dans config.yml) ---------------- */
    // getDataFolder() est RELATIF (plugins/McPanelConnector) : toujours passer par getAbsoluteFile() (cwd = racine du serveur)
    private File serverDir() { return getDataFolder().getAbsoluteFile().getParentFile().getParentFile(); }
    private File pluginsDir() { return new File(serverDir(), "plugins"); }

    private static String shQuote(String s) { return "'" + String.valueOf(s).replace("'", "'\\''") + "'"; }

    // start : lance start-cmd maintenant ; restart : watchdog qui attend la mort du JVM courant puis lance start-cmd, puis /stop
    private JsonObject controlStart(boolean waitStop) {
        reloadConfig(); // relit config.yml a chaque appel : edition de start-cmd sans redemarrer le serveur
        startCmd = getConfig().getString("start-cmd", "");
        if (startCmd == null || startCmd.trim().isEmpty()) {
            return err("start-cmd est vide dans plugins/McPanelConnector/config.yml (ex : java -Xmx4G -jar paper-26.2.jar --nogui)");
        }
        // SPAWN SYNCHRONE, AVANT le /stop : une tâche async du scheduler ne tournerait plus
        // une fois l'arrêt lancé -> le watchdog ne serait jamais créé
        final File dir = serverDir(); // racine du serveur (getDataFolder() est relatif -> getAbsoluteFile() désormais résolu via le cwd)
        final long pid = ProcessHandle.current().pid();
        final String cmd = startCmd.trim();
        try {
            StringBuilder sb = new StringBuilder("#!/usr/bin/env bash\n");
            if (waitStop) sb.append("while kill -0 ").append(pid).append(" 2>/dev/null; do sleep 2; done\n");
            sb.append("cd ").append(shQuote(dir.getAbsolutePath())).append("\n");
            sb.append("nohup setsid ").append(cmd).append(" >/dev/null 2>&1 &\n");
            File f = new File(dir, ".mcpanel-start.sh");
            Files.writeString(f.toPath(), sb.toString(), StandardCharsets.UTF_8);
            f.setExecutable(true);
            new ProcessBuilder("nohup", "setsid", "bash", f.getAbsolutePath())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            String msg = "CONTROL start" + (waitStop ? "/restart" : "") + " -> " + cmd;
            getLogger().info(msg); // visible dans logs/latest.log
            push(eventBuf, System.currentTimeMillis() + " " + msg);
        } catch (Exception e) {
            getLogger().warning("ERR start: " + e.getMessage());
            push(eventBuf, System.currentTimeMillis() + " ERR start: " + e.getMessage());
            return err("start: " + e.getMessage());
        }
        if (waitStop) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "stop");
        return ok();
    }

    /* ---------------- persistance stats ---------------- */

    private void loadStats() {
        installedAt = System.currentTimeMillis();
        try {
            JsonObject s = JsonParser.parseString(new String(Files.readAllBytes(statsFile), StandardCharsets.UTF_8)).getAsJsonObject();
            cmdCount = s.has("cmdCount") ? s.get("cmdCount").getAsInt() : 0;
            totalDeaths = s.has("totalDeaths") ? s.get("totalDeaths").getAsInt() : 0;
            recordPlayers = s.has("recordPlayers") ? s.get("recordPlayers").getAsInt() : 0;
            installedAt = s.has("installedAt") ? s.get("installedAt").getAsLong() : installedAt;
            if (s.has("killers")) for (Map.Entry<String, com.google.gson.JsonElement> e : s.getAsJsonObject("killers").entrySet()) killerCounts.put(e.getKey(), e.getValue().getAsInt());
        } catch (Exception ignored) {}
    }

    private void saveStats() {
        try {
            JsonObject s = new JsonObject();
            s.addProperty("cmdCount", cmdCount);
            s.addProperty("totalDeaths", totalDeaths);
            s.addProperty("recordPlayers", recordPlayers);
            s.addProperty("installedAt", installedAt);
            JsonObject k = new JsonObject();
            for (Map.Entry<String, Integer> e : killerCounts.entrySet()) k.addProperty(e.getKey(), e.getValue());
            s.add("killers", k);
            Files.writeString(statsFile, gson.toJson(s), StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    private void saveStatsAsync() {
        Bukkit.getScheduler().runTaskAsynchronously(this, this::saveStats);
    }

    /* ---------------- événements ---------------- */

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        push(eventBuf, System.currentTimeMillis() + " JOIN " + e.getPlayer().getName());
        int n = Bukkit.getOnlinePlayers().size();
        if (n > recordPlayers) { recordPlayers = n; saveStatsAsync(); }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        push(eventBuf, System.currentTimeMillis() + " QUIT " + e.getPlayer().getName());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        totalDeaths++;
        String killer = e.getEntity().getKiller() != null ? e.getEntity().getKiller().getName() : "environnement";
        killerCounts.merge(killer, 1, Integer::sum);
        push(eventBuf, System.currentTimeMillis() + " DEATH " + e.getEntity().getName() + " par " + killer);
        saveStatsAsync();
    }

    /* ---------------- commande /code (opérateurs uniquement) ---------------- */

    @Override
    public boolean onCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("code")) return false;
        // réservé aux opérateurs (plugin.yml: mcpanel.code, default: op) — la console est toujours autorisée
        if (!sender.isOp() && !(sender instanceof org.bukkit.command.ConsoleCommandSender)) {
            sender.sendMessage("§c[MC Panel] Seuls les opérateurs (ou la console) peuvent faire /code.");
            return true;
        }
        // /code : révoque l'ancienne clé API (les applis déjà appairées seront déconnectées -> 401)
        // puis émet un NOUVEAU code d'appairage à usage unique
        apiKey = randomToken(40);
        getConfig().set("api-key", apiKey);
        saveConfig();
        String code = randomCode();
        sender.sendMessage("§a[MC Panel] §fClé API régénérée (applis précédentes déconnectées). Nouveau code d'appairage : §e§l" + code + " §f(valable 5 min, 1 usage) — entrez-le dans l'appli MC Panel.");
        registerPairing(code);
        return true;
    }

    private void registerPairing(String code) {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                JsonObject o = new JsonObject();
                o.addProperty("code", code);
                o.addProperty("host", publicHost);
                o.addProperty("port", port);
                o.addProperty("apiKey", apiKey);
                o.addProperty("name", Bukkit.getMotd());
                URL u = new URL(pairServer + "/pair/register");
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) { os.write(gson.toJson(o).getBytes(StandardCharsets.UTF_8)); }
                int rc = c.getResponseCode();
                getLogger().info("Appairage code " + code + " -> HTTP " + rc);
            } catch (Exception e) {
                getLogger().warning("Impossible de contacter le serveur d'appariement (" + pairServer + ") : " + e.getMessage());
            }
        });
    }
}
