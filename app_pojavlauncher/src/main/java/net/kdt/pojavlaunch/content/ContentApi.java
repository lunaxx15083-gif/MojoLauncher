package net.kdt.pojavlaunch.content;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Клиент Modrinth для модов, текстур и шейдеров конкретной сборки.
 * Умеет: поиск, установку с обязательными зависимостями, обновление всех модов.
 */
public final class ContentApi {
    private static final String BASE = "https://api.modrinth.com/v2";
    private static final String UA = "MojoLauncherFork/1.0 (content browser)";

    private ContentApi() {}

    public enum Type {
        MOD("mod", "mods", "Моды"),
        RESOURCEPACK("resourcepack", "resourcepacks", "Текстуры"),
        SHADER("shader", "shaderpacks", "Шейдеры");

        public final String api, folder, title;

        Type(String api, String folder, String title) {
            this.api = api;
            this.folder = folder;
            this.title = title;
        }
    }

    /** Версия Minecraft и загрузчик сборки. loader может быть пустым (ванильная сборка). */
    public static final class Target {
        public String mcVersion = "";
        public String loader = "";

        /** Пробует определить версию и загрузчик по id версии сборки. Пользователь может поправить вручную. */
        public static Target fromVersionId(String versionId) {
            Target t = new Target();
            if (versionId == null) return t;
            String id = versionId.toLowerCase(Locale.ROOT);
            if (id.contains("neoforge")) t.loader = "neoforge";
            else if (id.contains("forge")) t.loader = "forge";
            else if (id.contains("quilt")) t.loader = "quilt";
            else if (id.contains("fabric")) t.loader = "fabric";

            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?<![\\d.])(1\\.\\d{1,2}(?:\\.\\d{1,2})?|2\\d\\.\\d{1,2}(?:\\.\\d{1,2})?)(?![\\d])")
                    .matcher(id);
            String first = null, last = null;
            while (m.find()) {
                if (first == null) first = m.group(1);
                last = m.group(1);
            }
            String pick = (t.loader.equals("fabric") || t.loader.equals("quilt")) ? last : first;
            if (pick != null && t.loader.equals("neoforge") && pick.matches("2\\d\\.\\d+.*")) {
                String[] p = pick.split("\\.");
                pick = "1." + p[0] + (p[1].equals("0") ? "" : "." + p[1]);
            }
            if (pick != null) t.mcVersion = pick;
            return t;
        }

        public String describe() {
            String v = mcVersion.isEmpty() ? "версия не определена" : mcVersion;
            String l = loader.isEmpty() ? "без загрузчика" : loader;
            return v + " · " + l;
        }
    }

    public static final class Project {
        public String id, title, description, iconUrl, author;
        public long downloads;
    }

    // ---------- сеть ----------

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    private static String request(String method, String url, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.getBytes("UTF-8"));
            }
        }
        int code = c.getResponseCode();
        String text = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) {
            throw new IOException("Ошибка сервера " + code);
        }
        return text;
    }

    // ---------- поиск ----------

    public static List<Project> search(Type type, Target t, String query, int offset)
            throws IOException, JSONException {
        JSONArray facets = new JSONArray();
        facets.put(new JSONArray().put("project_type:" + type.api));
        if (!t.mcVersion.isEmpty()) facets.put(new JSONArray().put("versions:" + t.mcVersion));
        if (type == Type.MOD && !t.loader.isEmpty()) facets.put(new JSONArray().put("categories:" + t.loader));

        String url = BASE + "/search?limit=20&offset=" + offset
                + "&index=" + (query.isEmpty() ? "downloads" : "relevance")
                + "&query=" + enc(query)
                + "&facets=" + enc(facets.toString());
        JSONArray hits = new JSONObject(request("GET", url, null)).getJSONArray("hits");
        List<Project> out = new ArrayList<>();
        for (int i = 0; i < hits.length(); i++) {
            JSONObject h = hits.getJSONObject(i);
            Project p = new Project();
            p.id = h.getString("project_id");
            p.title = h.optString("title", "?");
            p.description = h.optString("description", "");
            p.iconUrl = h.isNull("icon_url") ? null : h.optString("icon_url", null);
            p.author = h.optString("author", "");
            p.downloads = h.optLong("downloads", 0);
            out.add(p);
        }
        return out;
    }

    // ---------- версии и файлы ----------

    static JSONObject latestVersion(String projectIdOrSlug, Type type, Target t) throws IOException, JSONException {
        StringBuilder url = new StringBuilder(BASE + "/project/" + enc(projectIdOrSlug) + "/version?");
        if (!t.mcVersion.isEmpty())
            url.append("game_versions=").append(enc(new JSONArray().put(t.mcVersion).toString())).append('&');
        if (type == Type.MOD && !t.loader.isEmpty())
            url.append("loaders=").append(enc(new JSONArray().put(t.loader).toString()));
        JSONArray arr = new JSONArray(request("GET", url.toString(), null));
        if (arr.length() == 0) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject v = arr.getJSONObject(i);
            if ("release".equals(v.optString("version_type"))) return v;
        }
        return arr.getJSONObject(0);
    }

    static JSONObject primaryFile(JSONObject version) throws JSONException {
        JSONArray files = version.getJSONArray("files");
        for (int i = 0; i < files.length(); i++) {
            if (files.getJSONObject(i).optBoolean("primary")) return files.getJSONObject(i);
        }
        return files.getJSONObject(0);
    }

    private static String sha1(File f) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static File download(JSONObject file, File dir) throws IOException, JSONException {
        String name = new File(file.getString("filename")).getName(); // защита от путей вида ../
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Не могу создать папку " + dir);
        File out = new File(dir, name);
        File part = new File(dir, name + ".part");

        HttpURLConnection c = (HttpURLConnection) new URL(file.getString("url")).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", UA);
        if (c.getResponseCode() >= 400) throw new IOException("Не удалось скачать " + name);
        try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(part)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                md.update(buf, 0, n);
            }
            String expected = file.optJSONObject("hashes") == null ? "" : file.getJSONObject("hashes").optString("sha1", "");
            if (!expected.isEmpty() && !hex(md.digest()).equalsIgnoreCase(expected)) {
                part.delete();
                throw new IOException("Файл " + name + " скачался повреждённым, попробуй ещё раз");
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        if (out.exists() && !out.delete()) throw new IOException("Не могу заменить " + name);
        if (!part.renameTo(out)) throw new IOException("Не могу сохранить " + name);
        return out;
    }

    // ---------- установка ----------

    /** id проектов, которые уже стоят в папке (по хэшам файлов, чтобы не ставить дубли модов). */
    public static Map<String, String> installedProjects(File dir) {
        Map<String, String> result = new HashMap<>();
        try {
            File[] jars = dir.listFiles((d, n) -> n.endsWith(".jar"));
            if (jars == null || jars.length == 0) return result;
            JSONArray hashes = new JSONArray();
            Map<String, String> nameByHash = new HashMap<>();
            for (File f : jars) {
                String h = sha1(f);
                hashes.put(h);
                nameByHash.put(h, f.getName());
            }
            JSONObject body = new JSONObject().put("hashes", hashes).put("algorithm", "sha1");
            JSONObject res = new JSONObject(request("POST", BASE + "/version_files", body.toString()));
            Iterator<String> it = res.keys();
            while (it.hasNext()) {
                String h = it.next();
                result.put(res.getJSONObject(h).getString("project_id"), nameByHash.get(h));
            }
        } catch (Exception ignored) {
            // нет сети или неизвестные файлы: просто считаем, что ничего не определили
        }
        return result;
    }

    /**
     * Ставит проект в папку сборки. Для модов сам докачивает обязательные зависимости.
     * @return список установленных файлов (для показа пользователю)
     */
    public static List<String> install(String projectId, Type type, Target t, File gameDir) throws IOException, JSONException {
        File dir = new File(gameDir, type.folder);
        Set<String> visited = new HashSet<>();
        if (type == Type.MOD) visited.addAll(installedProjects(dir).keySet());
        if (visited.contains(projectId)) throw new IOException("Этот мод уже установлен");
        List<String> log = new ArrayList<>();
        installInto(projectId, type, t, dir, visited, 0, log, true);
        return log;
    }

    private static void installInto(String projectId, Type type, Target t, File dir, Set<String> visited,
                                    int depth, List<String> log, boolean required) throws IOException, JSONException {
        if (!visited.add(projectId) || depth > 3) return;
        JSONObject v = latestVersion(projectId, type, t);
        if (v == null) {
            if (required) throw new IOException("Нет подходящей версии для " + t.mcVersion + " " + t.loader);
            log.add("⚠ зависимость не найдена для этой версии: " + projectId);
            return;
        }
        File saved = download(primaryFile(v), dir);
        log.add(saved.getName());
        if (type != Type.MOD) return;
        JSONArray deps = v.optJSONArray("dependencies");
        if (deps == null) return;
        for (int i = 0; i < deps.length(); i++) {
            JSONObject d = deps.getJSONObject(i);
            if (!"required".equals(d.optString("dependency_type")) || d.isNull("project_id")) continue;
            try {
                installInto(d.getString("project_id"), Type.MOD, t, dir, visited, depth + 1, log, false);
            } catch (IOException e) {
                log.add("⚠ зависимость не установилась: " + e.getMessage());
            }
        }
    }

    // ---------- обновление ----------

    /** Обновляет все моды, найденные на Modrinth. Возвращает список «старый → новый». */
    public static List<String> updateAllMods(File gameDir, Target t) throws IOException, JSONException {
        File dir = new File(gameDir, Type.MOD.folder);
        File[] jars = dir.listFiles((d, n) -> n.endsWith(".jar"));
        List<String> log = new ArrayList<>();
        if (jars == null || jars.length == 0) return log;

        JSONArray hashes = new JSONArray();
        Map<String, File> byHash = new HashMap<>();
        for (File f : jars) {
            String h = sha1(f);
            hashes.put(h);
            byHash.put(h, f);
        }
        JSONObject body = new JSONObject().put("hashes", hashes).put("algorithm", "sha1");
        if (!t.loader.isEmpty()) body.put("loaders", new JSONArray().put(t.loader));
        if (!t.mcVersion.isEmpty()) body.put("game_versions", new JSONArray().put(t.mcVersion));

        JSONObject res = new JSONObject(request("POST", BASE + "/version_files/update", body.toString()));
        Iterator<String> it = res.keys();
        while (it.hasNext()) {
            String oldHash = it.next();
            JSONObject file = primaryFile(res.getJSONObject(oldHash));
            String newHash = file.optJSONObject("hashes") == null ? "" : file.getJSONObject("hashes").optString("sha1", "");
            if (newHash.equalsIgnoreCase(oldHash)) continue; // уже последняя версия
            File old = byHash.get(oldHash);
            File fresh = download(file, dir);
            if (old != null && !old.equals(fresh)) old.delete();
            log.add((old == null ? "?" : old.getName()) + " → " + fresh.getName());
        }
        return log;
    }
}
