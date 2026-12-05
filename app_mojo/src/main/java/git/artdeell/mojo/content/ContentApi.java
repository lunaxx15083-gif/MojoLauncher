package git.artdeell.mojo.content;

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
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Клиент Modrinth для модов, текстур и шейдеров конкретной сборки.
 * Умеет: поиск с фильтрами, подробности проекта, версии, установку с зависимостями,
 * проверку конфликтов, обновление модов.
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

    /** Файл в папке сборки, опознанный на Modrinth. */
    public static final class Installed {
        public String projectId, versionId, versionNumber, sha1;
        public File file;
        public JSONObject version;
    }

    public static final class Details {
        public String title = "", description = "", body = "", author = "", iconUrl, clientSide = "", serverSide = "";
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

    /** @param category категория Modrinth (или несколько через запятую, это «или»); пусто = без фильтра */
    public static List<Project> search(Type type, Target t, String query, int offset, String category)
            throws IOException, JSONException {
        JSONArray facets = new JSONArray();
        facets.put(new JSONArray().put("project_type:" + type.api));
        if (!t.mcVersion.isEmpty()) facets.put(new JSONArray().put("versions:" + t.mcVersion));
        if (type == Type.MOD && !t.loader.isEmpty()) facets.put(new JSONArray().put("categories:" + t.loader));
        if (category != null && !category.isEmpty()) {
            JSONArray any = new JSONArray();
            for (String c : category.split(",")) any.put("categories:" + c.trim());
            facets.put(any);
        }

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

    // ---------- подробности проекта ----------

    public static Details details(String projectId) throws IOException, JSONException {
        JSONObject p = new JSONObject(request("GET", BASE + "/project/" + enc(projectId), null));
        Details d = new Details();
        d.title = p.optString("title", "");
        d.description = p.optString("description", "");
        d.body = p.optString("body", "");
        d.downloads = p.optLong("downloads", 0);
        d.iconUrl = p.isNull("icon_url") ? null : p.optString("icon_url", null);
        d.clientSide = p.optString("client_side", "");
        d.serverSide = p.optString("server_side", "");
        try {
            JSONArray members = new JSONArray(request("GET", BASE + "/project/" + enc(projectId) + "/members", null));
            String name = "";
            for (int i = 0; i < members.length(); i++) {
                JSONObject m = members.getJSONObject(i);
                String nm = m.getJSONObject("user").optString("username", "");
                if (name.isEmpty()) name = nm;
                if ("owner".equalsIgnoreCase(m.optString("role"))) {
                    name = nm;
                    break;
                }
            }
            d.author = name;
        } catch (Exception ignored) {
            // автор не критичен
        }
        return d;
    }

    /** Названия проектов по id (одним запросом). */
    public static Map<String, String> projectTitles(Collection<String> ids) {
        Map<String, String> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray();
            for (String id : ids) arr.put(id);
            JSONArray res = new JSONArray(request("GET", BASE + "/projects?ids=" + enc(arr.toString()), null));
            for (int i = 0; i < res.length(); i++) {
                JSONObject o = res.getJSONObject(i);
                out.put(o.getString("id"), o.optString("title", o.getString("id")));
            }
        } catch (Exception ignored) {
            // без названий покажем id
        }
        return out;
    }

    // ---------- версии и файлы ----------

    /** Все подходящие версии проекта, новые первыми. */
    public static List<JSONObject> allVersions(String projectIdOrSlug, Type type, Target t) throws IOException, JSONException {
        StringBuilder url = new StringBuilder(BASE + "/project/" + enc(projectIdOrSlug) + "/version?");
        if (!t.mcVersion.isEmpty())
            url.append("game_versions=").append(enc(new JSONArray().put(t.mcVersion).toString())).append('&');
        if (type == Type.MOD && !t.loader.isEmpty())
            url.append("loaders=").append(enc(new JSONArray().put(t.loader).toString()));
        JSONArray arr = new JSONArray(request("GET", url.toString(), null));
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) out.add(arr.getJSONObject(i));
        return out;
    }

    /** Первая стабильная версия, а если таких нет, самая новая. */
    public static JSONObject bestVersion(List<JSONObject> versions) {
        if (versions.isEmpty()) return null;
        for (JSONObject v : versions) {
            if ("release".equals(v.optString("version_type"))) return v;
        }
        return versions.get(0);
    }

    static JSONObject latestVersion(String projectIdOrSlug, Type type, Target t) throws IOException, JSONException {
        return bestVersion(allVersions(projectIdOrSlug, type, t));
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

    // ---------- что уже установлено ----------

    /**
     * Файлы папки, опознанные на Modrinth по хэшу (работает и для файлов, поставленных вручную).
     * Ключ: id проекта. Отключённые (.disabled) и недокачанные (.part) файлы не учитываются.
     */
    public static Map<String, Installed> installedIn(File dir) {
        Map<String, Installed> result = new LinkedHashMap<>();
        try {
            File[] files = dir.listFiles(f -> f.isFile()
                    && !f.getName().endsWith(".part") && !f.getName().endsWith(".disabled"));
            if (files == null || files.length == 0) return result;
            JSONArray hashes = new JSONArray();
            Map<String, File> byHash = new HashMap<>();
            for (File f : files) {
                String h = sha1(f);
                hashes.put(h);
                byHash.put(h, f);
            }
            JSONObject body = new JSONObject().put("hashes", hashes).put("algorithm", "sha1");
            JSONObject res = new JSONObject(request("POST", BASE + "/version_files", body.toString()));
            Iterator<String> it = res.keys();
            while (it.hasNext()) {
                String h = it.next();
                JSONObject v = res.getJSONObject(h);
                Installed in = new Installed();
                in.projectId = v.getString("project_id");
                in.versionId = v.optString("id", "");
                in.versionNumber = v.optString("version_number", "");
                in.sha1 = h;
                in.file = byHash.get(h);
                in.version = v;
                result.put(in.projectId, in);
            }
        } catch (Exception ignored) {
            // нет сети или неизвестные файлы: просто считаем, что ничего не определили
        }
        return result;
    }

    /** id проектов, у которых вышла более новая версия для этой сборки. */
    public static Set<String> updatable(Map<String, Installed> installed, Target t) {
        Set<String> out = new HashSet<>();
        try {
            if (installed.isEmpty()) return out;
            JSONArray hashes = new JSONArray();
            for (Installed in : installed.values()) hashes.put(in.sha1);
            JSONObject body = new JSONObject().put("hashes", hashes).put("algorithm", "sha1");
            if (!t.loader.isEmpty()) body.put("loaders", new JSONArray().put(t.loader));
            if (!t.mcVersion.isEmpty()) body.put("game_versions", new JSONArray().put(t.mcVersion));
            JSONObject res = new JSONObject(request("POST", BASE + "/version_files/update", body.toString()));
            Iterator<String> it = res.keys();
            while (it.hasNext()) {
                String oldHash = it.next();
                JSONObject latest = res.getJSONObject(oldHash);
                JSONObject file = primaryFile(latest);
                String newHash = file.optJSONObject("hashes") == null ? "" : file.getJSONObject("hashes").optString("sha1", "");
                if (!newHash.isEmpty() && !newHash.equalsIgnoreCase(oldHash)) out.add(latest.getString("project_id"));
            }
        } catch (Exception ignored) {
            // без отметок об обновлениях
        }
        return out;
    }

    // ---------- конфликты ----------

    /**
     * Настоящие конфликты по данным Modrinth: у версии или у уже стоящих модов указана несовместимость.
     * @return человекочитаемые строки; пусто, если конфликтов нет
     */
    public static List<String> conflicts(String projectId, JSONObject version, Map<String, Installed> installed) {
        List<String[]> pairs = new ArrayList<>(); // {кто несовместим, с кем}; "NEW" = ставимый мод
        JSONArray deps = version.optJSONArray("dependencies");
        if (deps != null) {
            for (int i = 0; i < deps.length(); i++) {
                JSONObject d = deps.optJSONObject(i);
                if (d == null || !"incompatible".equals(d.optString("dependency_type")) || d.isNull("project_id")) continue;
                String other = d.optString("project_id");
                if (!other.equals(projectId) && installed.containsKey(other)) pairs.add(new String[]{"NEW", other});
            }
        }
        for (Installed in : installed.values()) {
            if (in.projectId.equals(projectId) || in.version == null) continue;
            JSONArray d2 = in.version.optJSONArray("dependencies");
            if (d2 == null) continue;
            for (int i = 0; i < d2.length(); i++) {
                JSONObject d = d2.optJSONObject(i);
                if (d == null || !"incompatible".equals(d.optString("dependency_type")) || d.isNull("project_id")) continue;
                if (projectId.equals(d.optString("project_id"))) pairs.add(new String[]{in.projectId, "NEW"});
            }
        }
        List<String> lines = new ArrayList<>();
        if (pairs.isEmpty()) return lines;
        Set<String> ids = new LinkedHashSet<>();
        for (String[] p : pairs) {
            if (!p[0].equals("NEW")) ids.add(p[0]);
            if (!p[1].equals("NEW")) ids.add(p[1]);
        }
        Map<String, String> names = projectTitles(ids);
        for (String[] p : pairs) {
            if (p[0].equals("NEW")) {
                lines.add("Этот мод несовместим с уже установленным «" + nameOf(names, p[1]) + "»");
            } else {
                lines.add("Установленный мод «" + nameOf(names, p[0]) + "» несовместим с этим");
            }
        }
        return lines;
    }

    private static String nameOf(Map<String, String> names, String id) {
        String n = names.get(id);
        return n == null ? id : n;
    }

    /** Обязательные зависимости версии (id проектов). */
    public static List<String> requiredDependencies(JSONObject version) {
        List<String> out = new ArrayList<>();
        JSONArray deps = version.optJSONArray("dependencies");
        if (deps == null) return out;
        for (int i = 0; i < deps.length(); i++) {
            JSONObject d = deps.optJSONObject(i);
            if (d != null && "required".equals(d.optString("dependency_type")) && !d.isNull("project_id"))
                out.add(d.optString("project_id"));
        }
        return out;
    }

    // ---------- установка ----------

    /**
     * Ставит выбранную версию. Если проект уже стоит в другой версии, старый файл удаляется.
     * Для модов докачивает обязательные зависимости.
     * @return список установленных файлов (для показа пользователю)
     */
    public static List<String> installVersion(String projectId, JSONObject version, Type type, Target t, File gameDir)
            throws IOException, JSONException {
        File dir = new File(gameDir, type.folder);
        Map<String, Installed> installed = installedIn(dir);
        Installed old = installed.get(projectId);
        Set<String> visited = new HashSet<>(installed.keySet());
        visited.add(projectId);
        List<String> log = new ArrayList<>();

        File saved = download(primaryFile(version), dir);
        log.add(saved.getName());
        if (old != null && old.file != null && !old.file.equals(saved) && old.file.delete()) {
            log.add("старая версия удалена: " + old.file.getName());
        }
        if (type == Type.MOD) {
            for (String dep : requiredDependencies(version)) {
                try {
                    installDependency(dep, t, dir, visited, 1, log);
                } catch (IOException e) {
                    log.add("⚠ зависимость не установилась: " + e.getMessage());
                }
            }
        }
        return log;
    }

    /** Ставит последнюю подходящую версию по id или короткому имени проекта (например, «iris»). */
    public static List<String> installLatest(String projectIdOrSlug, Type type, Target t, File gameDir)
            throws IOException, JSONException {
        JSONObject v = latestVersion(projectIdOrSlug, type, t);
        if (v == null) throw new IOException("Нет подходящей версии для " + t.describe());
        return installVersion(projectIdOrSlug, v, type, t, gameDir);
    }

    private static void installDependency(String projectId, Target t, File dir, Set<String> visited,
                                          int depth, List<String> log) throws IOException, JSONException {
        if (!visited.add(projectId) || depth > 3) return;
        JSONObject v = latestVersion(projectId, Type.MOD, t);
        if (v == null) {
            log.add("⚠ зависимость не найдена для этой версии: " + projectId);
            return;
        }
        log.add(download(primaryFile(v), dir).getName());
        for (String dep : requiredDependencies(v)) {
            try {
                installDependency(dep, t, dir, visited, depth + 1, log);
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

    // ---------- текст описания ----------

    /** Грубо превращает markdown/HTML описание Modrinth в обычный текст. */
    public static String plainText(String md) {
        if (md == null) return "";
        String s = md;
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
        s = s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("<[^>]+>", "");
        s = s.replaceAll("(?m)^#{1,6}\\s*", "");
        s = s.replace("**", "").replace("`", "");
        s = s.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").trim();
        if (s.length() > 4000) s = s.substring(0, 4000).trim() + "…";
        return s;
    }
}
