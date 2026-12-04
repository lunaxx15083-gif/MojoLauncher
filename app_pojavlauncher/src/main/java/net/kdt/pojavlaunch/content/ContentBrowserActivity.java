package net.kdt.pojavlaunch.content;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Экран «Контент сборки»: моды, текстуры и шейдеры одной сборки. Интерфейс собран кодом. */
public class ContentBrowserActivity extends Activity {
    private static final String EXTRA_DIR = "gameDir";
    private static final String EXTRA_VERSION = "versionId";

    // палитра в тон лаунчеру: тёмный фон и зелёные кнопки
    private static final int BG = 0xFF14181D, CARD = 0xFF1E252C, GREEN = 0xFF2E8B57,
            TAB_OFF = 0xFF2A333C, TEXT = 0xFFFFFFFF, MUTED = 0xFF9AA5B1, DANGER = 0xFFB3453D;

    public static void start(Context ctx, String gameDir, String versionId) {
        Intent i = new Intent(ctx, ContentBrowserActivity.class);
        i.putExtra(EXTRA_DIR, gameDir);
        i.putExtra(EXTRA_VERSION, versionId);
        ctx.startActivity(i);
    }

    private final ExecutorService mPool = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> mIcons = new LruCache<>(80);
    private final List<Object> mItems = new ArrayList<>(); // Project, File или String ("показать ещё")

    private File mGameDir;
    private ContentApi.Target mTarget;
    private ContentApi.Type mType = ContentApi.Type.MOD;
    private boolean mShowInstalled = false;
    private String mQuery = "";
    private int mOffset = 0;
    private boolean mLoading = false;

    private TextView mInfo, mEmpty;
    private Button[] mTabs;
    private Button mInstalledButton;
    private EditText mSearch;
    private ItemAdapter mAdapter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String dir = getIntent().getStringExtra(EXTRA_DIR);
        if (dir == null) {
            finish();
            return;
        }
        mGameDir = new File(dir);
        mTarget = ContentApi.Target.fromVersionId(getIntent().getStringExtra(EXTRA_VERSION));
        setContentView(buildUi());
        reload();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mPool.shutdownNow();
    }

    // ---------- интерфейс ----------

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private Button button(String text, int color) {
        Button bt = new Button(this);
        bt.setText(text);
        bt.setAllCaps(false);
        bt.setTextColor(TEXT);
        bt.setTextSize(14);
        bt.setTypeface(Typeface.DEFAULT_BOLD);
        bt.setBackground(round(color, 12));
        bt.setMinHeight(0);
        bt.setMinimumHeight(0);
        bt.setPadding(dp(14), dp(10), dp(14), dp(10));
        return bt;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            v.setPadding(dp(14) + ins.getSystemWindowInsetLeft(), dp(10) + ins.getSystemWindowInsetTop(),
                    dp(14) + ins.getSystemWindowInsetRight(), dp(10) + ins.getSystemWindowInsetBottom());
            return ins;
        });
        root.setPadding(dp(14), dp(10), dp(14), dp(10));

        // заголовок
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Контент сборки");
        title.setTextColor(TEXT);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        mInfo = new TextView(this);
        mInfo.setTextColor(MUTED);
        mInfo.setTextSize(13);
        titles.addView(title);
        titles.addView(mInfo);
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button edit = button("Изменить", TAB_OFF);
        edit.setOnClickListener(v -> showTargetDialog());
        head.addView(edit);
        root.addView(head);

        // вкладки
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        ContentApi.Type[] types = ContentApi.Type.values();
        mTabs = new Button[types.length];
        for (int i = 0; i < types.length; i++) {
            final ContentApi.Type type = types[i];
            Button tb = button(type.title, TAB_OFF);
            tb.setOnClickListener(v -> {
                mType = type;
                reload();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(i == 0 ? 0 : dp(6), dp(12), 0, 0);
            tabs.addView(tb, lp);
            mTabs[i] = tb;
        }
        root.addView(tabs);

        // поиск
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        mSearch = new EditText(this);
        mSearch.setHint("Поиск");
        mSearch.setHintTextColor(MUTED);
        mSearch.setTextColor(TEXT);
        mSearch.setSingleLine(true);
        mSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        mSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        mSearch.setBackground(round(CARD, 12));
        mSearch.setPadding(dp(14), dp(10), dp(14), dp(10));
        mSearch.setOnEditorActionListener((v, action, e) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                doSearch();
                return true;
            }
            return false;
        });
        searchRow.addView(mSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button go = button("Найти", GREEN);
        go.setOnClickListener(v -> doSearch());
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.setMargins(dp(6), 0, 0, 0);
        searchRow.addView(go, goLp);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.setMargins(0, dp(10), 0, dp(8));
        root.addView(searchRow, srLp);

        // список
        FrameLayoutHolder holder = new FrameLayoutHolder();
        root.addView(holder.frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // нижние кнопки
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        mInstalledButton = button("Установленные", TAB_OFF);
        mInstalledButton.setOnClickListener(v -> {
            mShowInstalled = !mShowInstalled;
            reload();
        });
        Button update = button("Обновить все моды", GREEN);
        update.setOnClickListener(v -> confirmUpdateAll());
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        l2.setMargins(dp(6), 0, 0, 0);
        bottom.addView(mInstalledButton, l1);
        bottom.addView(update, l2);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.setMargins(0, dp(8), 0, 0);
        root.addView(bottom, bLp);
        return root;
    }

    /** Список с подписью «пусто» поверх. */
    private final class FrameLayoutHolder {
        final android.widget.FrameLayout frame = new android.widget.FrameLayout(ContentBrowserActivity.this);

        FrameLayoutHolder() {
            ListView list = new ListView(ContentBrowserActivity.this);
            list.setDivider(null);
            list.setSelector(android.R.color.transparent);
            mAdapter = new ItemAdapter();
            list.setAdapter(mAdapter);
            mEmpty = new TextView(ContentBrowserActivity.this);
            mEmpty.setTextColor(MUTED);
            mEmpty.setGravity(Gravity.CENTER);
            mEmpty.setPadding(dp(24), dp(24), dp(24), dp(24));
            frame.addView(list, new android.widget.FrameLayout.LayoutParams(-1, -1));
            frame.addView(mEmpty, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
    }

    private void refreshChrome() {
        mInfo.setText(mTarget.describe());
        ContentApi.Type[] types = ContentApi.Type.values();
        for (int i = 0; i < types.length; i++) {
            mTabs[i].setBackground(round(types[i] == mType ? GREEN : TAB_OFF, 12));
        }
        mInstalledButton.setBackground(round(mShowInstalled ? GREEN : TAB_OFF, 12));
        mInstalledButton.setText(mShowInstalled ? "Каталог" : "Установленные");
        mSearch.setVisibility(mShowInstalled ? View.GONE : View.VISIBLE);
    }

    // ---------- загрузка списков ----------

    private void doSearch() {
        mQuery = mSearch.getText().toString().trim();
        reload();
    }

    private void reload() {
        mOffset = 0;
        mItems.clear();
        mAdapter.notifyDataSetChanged();
        refreshChrome();
        if (mShowInstalled) {
            File[] files = new File(mGameDir, mType.folder).listFiles(f -> !f.getName().endsWith(".part"));
            if (files != null) {
                java.util.Arrays.sort(files, (a, c) -> a.getName().compareToIgnoreCase(c.getName()));
                for (File f : files) mItems.add(f);
            }
            mEmpty.setText(mItems.isEmpty() ? "В этой сборке пока ничего нет" : "");
            mAdapter.notifyDataSetChanged();
        } else {
            loadMore();
        }
    }

    private void loadMore() {
        if (mLoading) return;
        mLoading = true;
        mEmpty.setText(mItems.isEmpty() ? "Загрузка…" : "");
        final ContentApi.Type type = mType;
        final String q = mQuery;
        final int off = mOffset;
        mPool.execute(() -> {
            try {
                List<ContentApi.Project> res = ContentApi.search(type, mTarget, q, off);
                runOnUiThread(() -> {
                    if (type != mType || mShowInstalled) {
                        mLoading = false;
                        return;
                    }
                    if (!mItems.isEmpty() && mItems.get(mItems.size() - 1) instanceof String)
                        mItems.remove(mItems.size() - 1);
                    mItems.addAll(res);
                    mOffset += res.size();
                    if (res.size() >= 20) mItems.add("more");
                    mEmpty.setText(mItems.isEmpty() ? "Ничего не найдено для этой версии" : "");
                    mAdapter.notifyDataSetChanged();
                    mLoading = false;
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    mLoading = false;
                    mEmpty.setText(mItems.isEmpty() ? "Не удалось загрузить список. Проверь интернет." : "");
                    Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    // ---------- действия ----------

    private boolean needLoaderFor(ContentApi.Type type) {
        if (type == ContentApi.Type.MOD && mTarget.loader.isEmpty()) {
            Toast.makeText(this, "Для модов нужен загрузчик (Fabric, Forge…). Нажми «Изменить».", Toast.LENGTH_LONG).show();
            return true;
        }
        return false;
    }

    private void onInstall(ContentApi.Project p) {
        if (needLoaderFor(mType)) return;
        if (mType == ContentApi.Type.SHADER) {
            showShaderWarning(p);
        } else {
            runInstall(p.id, mType, false);
        }
    }

    /** Предупреждаем про шейдеры: нужен мощный GPU и мод Iris. */
    private void showShaderWarning(ContentApi.Project p) {
        boolean hasIris = false;
        File[] mods = new File(mGameDir, "mods").listFiles();
        if (mods != null) {
            for (File f : mods) if (f.getName().toLowerCase().contains("iris")) hasIris = true;
        }
        boolean canIris = !hasIris && (mTarget.loader.equals("fabric") || mTarget.loader.equals("quilt"));
        StringBuilder msg = new StringBuilder("Шейдеры требуют мощный GPU. На телефонах с Mali (например, Pixel) они часто сильно лагают.");
        if (!hasIris) msg.append("\n\nЕщё нужен мод Iris (вместе с Sodium) на Fabric или Quilt, без него шейдеры не заработают.");
        AlertDialog.Builder d = new AlertDialog.Builder(this)
                .setTitle("Шейдеры: что нужно знать")
                .setMessage(msg)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Установить", (x, y) -> runInstall(p.id, ContentApi.Type.SHADER, false));
        if (canIris) {
            d.setNeutralButton("Шейдеры и Iris", (x, y) -> runInstall(p.id, ContentApi.Type.SHADER, true));
        }
        d.show();
    }

    private AlertDialog busy(String text) {
        AlertDialog dlg = new AlertDialog.Builder(this).setMessage(text).setCancelable(false).create();
        dlg.show();
        return dlg;
    }

    private void showResult(String title, List<String> lines, Throwable error) {
        StringBuilder sb = new StringBuilder();
        if (error != null) sb.append(error.getMessage() == null ? error.toString() : error.getMessage());
        else if (lines.isEmpty()) sb.append("Всё уже актуально.");
        else for (String s : lines) sb.append(s.startsWith("⚠") ? "" : "• ").append(s).append('\n');
        new AlertDialog.Builder(this).setTitle(error != null ? "Не получилось" : title)
                .setMessage(sb.toString().trim()).setPositiveButton("Ок", null).show();
    }

    private void runInstall(String projectId, ContentApi.Type type, boolean withIris) {
        AlertDialog dlg = busy("Скачиваю…");
        mPool.execute(() -> {
            List<String> log = new ArrayList<>();
            Throwable err = null;
            try {
                log.addAll(ContentApi.install(projectId, type, mTarget, mGameDir));
                if (withIris) {
                    // Iris тянет Sodium сам как обязательную зависимость
                    try {
                        log.addAll(ContentApi.install("iris", ContentApi.Type.MOD, mTarget, mGameDir));
                    } catch (Exception e) {
                        log.add("⚠ Iris не установился: " + e.getMessage());
                    }
                }
            } catch (Exception e) {
                err = e;
            }
            final Throwable fe = err;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                dlg.dismiss();
                showResult("Установлено", log, fe);
            });
        });
    }

    private void confirmUpdateAll() {
        new AlertDialog.Builder(this)
                .setTitle("Обновить все моды?")
                .setMessage("Лаунчер проверит моды этой сборки на Modrinth и заменит старые версии новыми (для " + mTarget.describe() + ").")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Обновить", (x, y) -> {
                    AlertDialog dlg = busy("Проверяю обновления…");
                    mPool.execute(() -> {
                        List<String> log = new ArrayList<>();
                        Throwable err = null;
                        try {
                            log.addAll(ContentApi.updateAllMods(mGameDir, mTarget));
                        } catch (Exception e) {
                            err = e;
                        }
                        final Throwable fe = err;
                        runOnUiThread(() -> {
                            if (isDestroyed()) return;
                            dlg.dismiss();
                            showResult("Обновлено", log, fe);
                            if (mShowInstalled) reload();
                        });
                    });
                }).show();
    }

    private void confirmDelete(File f) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить?")
                .setMessage(f.getName())
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (x, y) -> {
                    if (f.delete()) reload();
                    else Toast.makeText(this, "Не удалось удалить файл", Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void showTargetDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText ver = new EditText(this);
        ver.setHint("Версия Minecraft, например 1.21.11");
        ver.setText(mTarget.mcVersion);
        ver.setSingleLine(true);
        EditText loader = new EditText(this);
        loader.setHint("Загрузчик: fabric, forge, neoforge, quilt или пусто");
        loader.setText(mTarget.loader);
        loader.setSingleLine(true);
        box.addView(ver);
        box.addView(loader);
        new AlertDialog.Builder(this)
                .setTitle("Версия и загрузчик сборки")
                .setMessage("Лаунчер определил их сам. Если ошибся, поправь.")
                .setView(box)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Готово", (x, y) -> {
                    mTarget.mcVersion = ver.getText().toString().trim();
                    mTarget.loader = loader.getText().toString().trim().toLowerCase();
                    reload();
                }).show();
    }

    // ---------- иконки ----------

    private void loadIcon(String url, ImageView view) {
        view.setTag(url);
        view.setImageDrawable(round(TAB_OFF, 10));
        if (url == null) return;
        Bitmap cached = mIcons.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        mPool.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", "MojoLauncherFork/1.0");
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap raw = BitmapFactory.decodeStream(in);
                    if (raw == null) return;
                    Bitmap small = Bitmap.createScaledBitmap(raw, 96, 96, true);
                    mIcons.put(url, small);
                    runOnUiThread(() -> {
                        if (url.equals(view.getTag())) view.setImageBitmap(small);
                    });
                }
            } catch (Exception ignored) {
                // без иконки тоже нормально
            }
        });
    }

    // ---------- список ----------

    private final class ItemAdapter extends BaseAdapter {
        @Override public int getCount() { return mItems.size(); }
        @Override public Object getItem(int i) { return mItems.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Object item = mItems.get(pos);
            LinearLayout row = new LinearLayout(ContentBrowserActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(round(CARD, 14));
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout wrap = new LinearLayout(ContentBrowserActivity.this);
            wrap.setPadding(0, dp(3), 0, dp(3));
            wrap.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (item instanceof String) { // «показать ещё»
                row.setGravity(Gravity.CENTER);
                TextView more = new TextView(ContentBrowserActivity.this);
                more.setText("Показать ещё");
                more.setTextColor(GREEN);
                more.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(more);
                row.setOnClickListener(v -> loadMore());
                return wrap;
            }

            ImageView icon = new ImageView(ContentBrowserActivity.this);
            row.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));

            LinearLayout texts = new LinearLayout(ContentBrowserActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            tLp.setMargins(dp(12), 0, dp(8), 0);
            TextView name = new TextView(ContentBrowserActivity.this);
            name.setTextColor(TEXT);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = new TextView(ContentBrowserActivity.this);
            sub.setTextColor(MUTED);
            sub.setTextSize(12);
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name);
            texts.addView(sub);
            row.addView(texts, tLp);

            Button act;
            if (item instanceof ContentApi.Project) {
                ContentApi.Project p = (ContentApi.Project) item;
                name.setText(p.title);
                sub.setText(p.description);
                loadIcon(p.iconUrl, icon);
                act = button("Установить", GREEN);
                act.setOnClickListener(v -> onInstall(p));
            } else {
                File f = (File) item;
                name.setText(f.getName());
                sub.setText(String.format(java.util.Locale.ROOT, "%.1f МБ", f.length() / 1048576.0));
                loadIcon(null, icon);
                act = button("Удалить", DANGER);
                act.setOnClickListener(v -> confirmDelete(f));
            }
            act.setFocusable(false);
            row.addView(act);
            return wrap;
        }
    }
}
