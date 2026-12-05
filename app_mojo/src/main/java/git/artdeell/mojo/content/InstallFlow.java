package git.artdeell.mojo.content;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

/** Общий сценарий установки: предупреждение про шейдеры, проверка конфликтов, скачивание, итог. */
final class InstallFlow {
    private interface BoolCallback {
        void run(boolean value);
    }

    private InstallFlow() {}

    /**
     * @param version конкретная версия или null (тогда берётся последняя подходящая)
     * @param onDone  вызывается после завершения установки (успешной или нет)
     */
    static void start(Activity a, ExecutorService pool, ContentApi.Type type, ContentApi.Target t, File gameDir,
                      String projectId, JSONObject version, Runnable onDone) {
        if (type == ContentApi.Type.MOD && t.loader.isEmpty()) {
            Toast.makeText(a, "Для модов нужен загрузчик (Fabric, Forge…). Открой «Настройки поиска».", Toast.LENGTH_LONG).show();
            return;
        }
        if (type == ContentApi.Type.SHADER) {
            shaderWarning(a, t, gameDir, withIris -> check(a, pool, type, t, gameDir, projectId, version, withIris, onDone));
            return;
        }
        check(a, pool, type, t, gameDir, projectId, version, false, onDone);
    }

    private static void shaderWarning(Activity a, ContentApi.Target t, File gameDir, BoolCallback cb) {
        boolean hasIris = false;
        File[] mods = new File(gameDir, "mods").listFiles();
        if (mods != null) {
            for (File f : mods) if (f.getName().toLowerCase().contains("iris")) hasIris = true;
        }
        boolean canIris = !hasIris && (t.loader.equals("fabric") || t.loader.equals("quilt"));
        StringBuilder msg = new StringBuilder("Шейдеры требуют мощный GPU. На телефонах с Mali (например, Pixel) они часто сильно лагают.");
        if (!hasIris) msg.append("\n\nЕщё нужен мод Iris (вместе с Sodium) на Fabric или Quilt, без него шейдеры не заработают.");
        AlertDialog.Builder d = new AlertDialog.Builder(a)
                .setTitle("Шейдеры: что нужно знать")
                .setMessage(msg)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Установить", (x, y) -> cb.run(false));
        if (canIris) d.setNeutralButton("Шейдеры и Iris", (x, y) -> cb.run(true));
        d.show();
    }

    private static AlertDialog busy(Activity a, String text) {
        AlertDialog dlg = new AlertDialog.Builder(a).setMessage(text).setCancelable(false).create();
        dlg.show();
        return dlg;
    }

    private static void run(Activity a, ExecutorService pool, Runnable job) {
        try {
            pool.execute(job);
        } catch (RejectedExecutionException ignored) {
            // экран закрыт
        }
    }

    private static void check(Activity a, ExecutorService pool, ContentApi.Type type, ContentApi.Target t, File gameDir,
                              String projectId, JSONObject version, boolean withIris, Runnable onDone) {
        AlertDialog dlg = busy(a, "Проверяю…");
        run(a, pool, () -> {
            try {
                JSONObject v = version != null ? version : ContentApi.latestVersion(projectId, type, t);
                if (v == null) throw new IOException("Нет подходящей версии для " + t.describe());
                List<String> conflicts = type == ContentApi.Type.MOD
                        ? ContentApi.conflicts(projectId, v, ContentApi.installedIn(new File(gameDir, type.folder)))
                        : new ArrayList<String>();
                a.runOnUiThread(() -> {
                    if (a.isDestroyed()) return;
                    dlg.dismiss();
                    if (conflicts.isEmpty()) {
                        install(a, pool, type, t, gameDir, projectId, v, withIris, onDone);
                    } else {
                        confirmConflicts(a, conflicts, () -> install(a, pool, type, t, gameDir, projectId, v, withIris, onDone));
                    }
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> {
                    if (a.isDestroyed()) return;
                    dlg.dismiss();
                    showResult(a, "", null, e);
                });
            }
        });
    }

    private static void confirmConflicts(Activity a, List<String> conflicts, Runnable proceed) {
        StringBuilder sb = new StringBuilder();
        for (String s : conflicts) sb.append("• ").append(s).append('\n');
        sb.append("\nС такими модами игра может вылетать.");
        new AlertDialog.Builder(a)
                .setTitle("Найден конфликт")
                .setMessage(sb.toString().trim())
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Всё равно установить", (x, y) -> proceed.run())
                .show();
    }

    private static void install(Activity a, ExecutorService pool, ContentApi.Type type, ContentApi.Target t, File gameDir,
                                String projectId, JSONObject v, boolean withIris, Runnable onDone) {
        AlertDialog dlg = busy(a, "Скачиваю…");
        run(a, pool, () -> {
            List<String> log = new ArrayList<>();
            Throwable err = null;
            try {
                log.addAll(ContentApi.installVersion(projectId, v, type, t, gameDir));
                if (withIris) {
                    try {
                        log.addAll(ContentApi.installLatest("iris", ContentApi.Type.MOD, t, gameDir));
                    } catch (Exception e) {
                        log.add("⚠ Iris не установился: " + e.getMessage());
                    }
                }
            } catch (Exception e) {
                err = e;
            }
            final Throwable fe = err;
            a.runOnUiThread(() -> {
                if (a.isDestroyed()) return;
                dlg.dismiss();
                showResult(a, "Установлено", log, fe);
                if (onDone != null) onDone.run();
            });
        });
    }

    static void showResult(Activity a, String title, List<String> lines, Throwable error) {
        StringBuilder sb = new StringBuilder();
        if (error != null) sb.append(error.getMessage() == null ? error.toString() : error.getMessage());
        else if (lines == null || lines.isEmpty()) sb.append("Всё уже актуально.");
        else for (String s : lines) sb.append(s.startsWith("⚠") ? "" : "• ").append(s).append('\n');
        new AlertDialog.Builder(a).setTitle(error != null ? "Не получилось" : title)
                .setMessage(sb.toString().trim()).setPositiveButton("Ок", null).show();
    }
}
