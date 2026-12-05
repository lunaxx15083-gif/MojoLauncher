package git.artdeell.mojo.content;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Экран «Контент сборки»: моды, текстуры и шейдеры одной сборки. Интерфейс собран кодом. */
public class ContentBrowserActivity extends Activity {
    private static final String EXTRA_DIR = "gameDir";
    private static final String EXTRA_VERSION = "versionId";

    public static void start(Context ctx, String gameDir, String versionId) {
        Intent i = new Intent(ctx, ContentBrowserActivity.class);
        i.putExtra(EXTRA_DIR, gameDir);
        i.putExtra(EXTRA_VERSION, versionId);
        ctx.startActivity(i);
    }

    private final ExecutorService mPool = Executors.newFixedThreadPool(3);
    private final List<Object> mItems = new ArrayList<>(); // Project, File или String ("показать ещё")

    private File mGameDir;
    private ContentApi.Target mTarget;
    private ContentApi.Type mType = ContentApi.Type.MOD;
    private boolean mShowInstalled = false;
    private boolean mHideInstalled = false;
    private int mCategory = 0;
    private String mQuery = "";
    private int mOffset = 0;
    private boolean mLoading = false;
    private int mGeneration = 0;
    private boolean mFirstResume = true;

    private Map<String, ContentApi.Installed> mInstalled = new HashMap<>();
    private Set<String> mUpdatable = new HashSet<>();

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
    protected void onResume() {
        super.onResume();
        if (mFirstResume) {
            mFirstResume = false;
            return;
        }
        refreshInstalledState(); // вернулись с экрана мода: могло что-то поставиться
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mPool.shutdownNow();
    }

    // ---------- интерфейс ----------

    private int dp(int v) {
        return UiKit.dp(this, v);
    }

    private Button button(String text, int color) {
        return UiKit.button(this, text, color);
    }

    private void execute(Runnable r) {
        try {
            mPool.execute(r);
        } catch (RejectedExecutionException ignored) {
            // экран закрыт
        }
    }

    private ContentApi.Target snapshot() {
        ContentApi.Target t = new ContentApi.Target();
        t.mcVersion = mTarget.mcVersion;
        t.loader = mTarget.loader;
        return t;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG);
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
        title.setTextColor(UiKit.TEXT);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        mInfo = new TextView(this);
        mInfo.setTextColor(UiKit.MUTED);
        mInfo.setTextSize(13);
        titles.addView(title);
        titles.addView(mInfo);
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button settings = button("Настройки поиска", UiKit.TAB_OFF);
        settings.setOnClickListener(v -> showSettingsDialog());
        head.addView(settings);
        root.addView(head);

        // вкладки
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        ContentApi.Type[] types = ContentApi.Type.values();
        mTabs = new Button[types.length];
        for (int i = 0; i < types.length; i++) {
            final ContentApi.Type type = types[i];
            Button tb = button(type.title, UiKit.TAB_OFF);
            tb.setOnClickListener(v -> {
                mType = type;
                mCategory = 0;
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
        mSearch.setHintTextColor(UiKit.MUTED);
        mSearch.setTextColor(UiKit.TEXT);
        mSearch.setSingleLine(true);
        mSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        mSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        mSearch.setBackground(UiKit.round(this, UiKit.CARD, 12));
        mSearch.setPadding(dp(14), dp(10), dp(14), dp(10));
        mSearch.setOnEditorActionListener((v, action, e) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                doSearch();
                return true;
            }
            return false;
        });
        searchRow.addView(mSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button go = button("Найти", UiKit.GREEN);
        go.setOnClickListener(v -> doSearch());
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.setMargins(dp(6), 0, 0, 0);
        searchRow.addView(go, goLp);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.setMargins(0, dp(10), 0, dp(8));
        root.addView(searchRow, srLp);

        // список с подписью «пусто» поверх
        FrameLayout frame = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        mAdapter = new ItemAdapter();
        list.setAdapter(mAdapter);
        mEmpty = new TextView(this);
        mEmpty.setTextColor(UiKit.MUTED);
        mEmpty.setGravity(Gravity.CENTER);
        mEmpty.setPadding(dp(24), dp(24), dp(24), dp(24));
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(mEmpty, new FrameLayout.LayoutParams(-1, -1));
        root.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // нижние кнопки
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        mInstalledButton = button("Установленные", UiKit.TAB_OFF);
        mInstalledButton.setOnClickListener(v -> {
            mShowInstalled = !mShowInstalled;
            reload();
        });
        Button update = button("Обновить все моды", UiKit.GREEN);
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

    private void refreshChrome() {
        String[][] cats = UiKit.categories(mType);
        StringBuilder info = new StringBuilder(mTarget.describe());
        if (mCategory > 0 && mCategory < cats.length) info.append(" · ").append(cats[mCategory][0]);
        if (mHideInstalled && !mShowInstalled) info.append(" · без установленных");
        mInfo.setText(info);
        ContentApi.Type[] types = ContentApi.Type.values();
        for (int i = 0; i < types.length; i++) {
            mTabs[i].setBackground(UiKit.round(this, types[i] == mType ? UiKit.GREEN : UiKit.TAB_OFF, 12));
        }
        mInstalledButton.setBackground(UiKit.round(this, mShowInstalled ? UiKit.GREEN : UiKit.TAB_OFF, 12));
        mInstalledButton.setText(mShowInstalled ? "Каталог" : "Установленные");
        mSearch.setVisibility(mShowInstalled ? View.GONE : View.VISIBLE);
    }

    // ---------- настройки поиска ----------

    private void showSettingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        TextView source = new TextView(this);
        source.setText("Источник: Modrinth\n(CurseForge пока недоступен)");
        source.setPadding(0, 0, 0, dp(8));

        EditText ver = new EditText(this);
        ver.setHint("Версия Minecraft, например 1.21.11");
        ver.setText(mTarget.mcVersion);
        ver.setSingleLine(true);
        EditText loader = new EditText(this);
        loader.setHint("Загрузчик: fabric, forge, neoforge, quilt или пусто");
        loader.setText(mTarget.loader);
        loader.setSingleLine(true);

        String[][] cats = UiKit.categories(mType);
        String[] labels = new String[cats.length];
        for (int i = 0; i < cats.length; i++) labels[i] = cats[i][0];
        TextView catTitle = new TextView(this);
        catTitle.setText("Категория");
        catTitle.setPadding(0, dp(10), 0, 0);
        Spinner cat = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        cat.setAdapter(adapter);
        cat.setSelection(Math.min(mCategory, labels.length - 1));

        CheckBox hide = new CheckBox(this);
        hide.setText("Скрыть установленные в каталоге");
        hide.setChecked(mHideInstalled);

        box.addView(source);
        box.addView(ver);
        box.addView(loader);
        box.addView(catTitle);
        box.addView(cat);
        box.addView(hide);

        new AlertDialog.Builder(this)
                .setTitle("Настройки поиска")
                .setView(box)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Применить", (x, y) -> {
                    mTarget.mcVersion = ver.getText().toString().trim();
                    mTarget.loader = loader.getText().toString().trim().toLowerCase();
                    mCategory = cat.getSelectedItemPosition();
                    mHideInstalled = hide.isChecked();
                    reload();
                }).show();
    }

    // ---------- загрузка списков ----------

    private void doSearch() {
        mQuery = mSearch.getText().toString().trim();
        reload();
    }

    private void reload() {
        mGeneration++;
        final int gen = mGeneration;
        mOffset = 0;
        mLoading = false;
        mItems.clear();
        mAdapter.notifyDataSetChanged();
        refreshChrome();
        if (mShowInstalled) {
            showInstalledFiles();
            return;
        }
        mEmpty.setText("Загрузка…");
        final ContentApi.Type type = mType;
        final ContentApi.Target tgt = snapshot();
        execute(() -> {
            Map<String, ContentApi.Installed> inst = ContentApi.installedIn(new File(mGameDir, type.folder));
            Set<String> upd = type == ContentApi.Type.MOD ? ContentApi.updatable(inst, tgt) : new HashSet<String>();
            runOnUiThread(() -> {
                if (isDestroyed() || gen != mGeneration) return;
                mInstalled = inst;
                mUpdatable = upd;
                loadMore();
            });
        });
    }

    /** Заново читаем, что стоит в папке (после установки), не трогая список результатов. */
    private void refreshInstalledState() {
        final int gen = mGeneration;
        final ContentApi.Type type = mType;
        final ContentApi.Target tgt = snapshot();
        execute(() -> {
            Map<String, ContentApi.Installed> inst = ContentApi.installedIn(new File(mGameDir, type.folder));
            Set<String> upd = type == ContentApi.Type.MOD ? ContentApi.updatable(inst, tgt) : new HashSet<String>();
            runOnUiThread(() -> {
                if (isDestroyed() || gen != mGeneration) return;
                mInstalled = inst;
                mUpdatable = upd;
                if (mShowInstalled) showInstalledFiles();
                else mAdapter.notifyDataSetChanged();
            });
        });
    }

    private void showInstalledFiles() {
        mItems.clear();
        File[] files = new File(mGameDir, mType.folder).listFiles(f -> f.isFile() && !f.getName().endsWith(".part"));
        if (files != null) {
            Arrays.sort(files, (a, c) -> a.getName().compareToIgnoreCase(c.getName()));
            mItems.addAll(Arrays.asList(files));
        }
        mEmpty.setText(mItems.isEmpty() ? "В этой сборке пока ничего нет" : "");
        mAdapter.notifyDataSetChanged();
    }

    private void loadMore() {
        if (mLoading) return;
        mLoading = true;
        mEmpty.setText(mItems.isEmpty() ? "Загрузка…" : "");
        final int gen = mGeneration;
        final ContentApi.Type type = mType;
        final String q = mQuery;
        final int off = mOffset;
        final ContentApi.Target tgt = snapshot();
        final String[][] cats = UiKit.categories(type);
        final String category = mCategory < cats.length ? cats[mCategory][1] : "";
        execute(() -> {
            try {
                List<ContentApi.Project> res = ContentApi.search(type, tgt, q, off, category);
                runOnUiThread(() -> {
                    if (isDestroyed() || gen != mGeneration) return;
                    mLoading = false;
                    if (!mItems.isEmpty() && mItems.get(mItems.size() - 1) instanceof String)
                        mItems.remove(mItems.size() - 1);
                    for (ContentApi.Project p : res) {
                        if (mHideInstalled && mInstalled.containsKey(p.id)) continue;
                        mItems.add(p);
                    }
                    mOffset += res.size();
                    if (res.size() >= 20) mItems.add("more");
                    mEmpty.setText(mItems.isEmpty() ? "Ничего не найдено для этих настроек" : "");
                    mAdapter.notifyDataSetChanged();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || gen != mGeneration) return;
                    mLoading = false;
                    mEmpty.setText(mItems.isEmpty() ? "Не удалось загрузить список. Проверь интернет." : "");
                    Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    // ---------- действия ----------

    private void openDetails(ContentApi.Project p) {
        ContentDetailActivity.start(this, p, mType, mGameDir, snapshot());
    }

    private void quickInstall(ContentApi.Project p) {
        InstallFlow.start(this, mPool, mType, snapshot(), mGameDir, p.id, null, this::refreshInstalledState);
    }

    private void confirmUpdateAll() {
        new AlertDialog.Builder(this)
                .setTitle("Обновить все моды?")
                .setMessage("Лаунчер проверит моды этой сборки на Modrinth и заменит старые версии новыми (для " + mTarget.describe() + ").")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Обновить", (x, y) -> {
                    AlertDialog dlg = new AlertDialog.Builder(this).setMessage("Проверяю обновления…").setCancelable(false).create();
                    dlg.show();
                    final ContentApi.Target tgt = snapshot();
                    execute(() -> {
                        List<String> log = new ArrayList<>();
                        Throwable err = null;
                        try {
                            log.addAll(ContentApi.updateAllMods(mGameDir, tgt));
                        } catch (Exception e) {
                            err = e;
                        }
                        final Throwable fe = err;
                        runOnUiThread(() -> {
                            if (isDestroyed()) return;
                            dlg.dismiss();
                            InstallFlow.showResult(this, "Обновлено", log, fe);
                            refreshInstalledState();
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

    /** Отключить мод без удаления: файл получает суффикс .disabled, и игра его не загружает. */
    private void toggleDisabled(File f) {
        String name = f.getName();
        boolean disabled = name.endsWith(".disabled");
        String newName = disabled ? name.substring(0, name.length() - ".disabled".length()) : name + ".disabled";
        if (f.renameTo(new File(f.getParentFile(), newName))) reload();
        else Toast.makeText(this, "Не удалось переименовать файл", Toast.LENGTH_SHORT).show();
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
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout wrap = new LinearLayout(ContentBrowserActivity.this);
            wrap.setPadding(0, dp(3), 0, dp(3));
            wrap.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (item instanceof String) { // «показать ещё»
                row.setBackground(UiKit.round(ContentBrowserActivity.this, UiKit.CARD, 14));
                row.setGravity(Gravity.CENTER);
                TextView more = new TextView(ContentBrowserActivity.this);
                more.setText("Показать ещё");
                more.setTextColor(UiKit.GREEN);
                more.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(more);
                row.setOnClickListener(v -> loadMore());
                return wrap;
            }

            boolean installed = item instanceof ContentApi.Project && mInstalled.containsKey(((ContentApi.Project) item).id);
            boolean disabledFile = item instanceof File && ((File) item).getName().endsWith(".disabled");
            boolean dim = installed || disabledFile;
            row.setBackground(UiKit.round(ContentBrowserActivity.this, dim ? UiKit.CARD_OFF : UiKit.CARD, 14));

            ImageView icon = new ImageView(ContentBrowserActivity.this);
            row.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));

            LinearLayout texts = new LinearLayout(ContentBrowserActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            tLp.setMargins(dp(12), 0, dp(8), 0);
            TextView name = new TextView(ContentBrowserActivity.this);
            name.setTextColor(dim ? UiKit.MUTED : UiKit.TEXT);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = new TextView(ContentBrowserActivity.this);
            sub.setTextColor(UiKit.MUTED);
            sub.setTextSize(12);
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name);
            texts.addView(sub);
            row.addView(texts, tLp);

            if (item instanceof ContentApi.Project) {
                ContentApi.Project p = (ContentApi.Project) item;
                name.setText(p.title);
                sub.setText((mUpdatable.contains(p.id) ? "↑ Есть обновление · " : "") + p.description);
                UiKit.loadIcon(ContentBrowserActivity.this, mPool, p.iconUrl, icon, installed);
                Button act = button(installed ? "Версии" : "Установить", installed ? UiKit.TAB_OFF : UiKit.GREEN);
                act.setFocusable(false);
                act.setOnClickListener(v -> {
                    if (installed) openDetails(p);
                    else quickInstall(p);
                });
                row.addView(act);
                row.setOnClickListener(v -> openDetails(p));
            } else {
                File f = (File) item;
                String shown = disabledFile ? f.getName().substring(0, f.getName().length() - ".disabled".length()) : f.getName();
                name.setText(shown);
                sub.setText(String.format(java.util.Locale.ROOT, "%.1f МБ", f.length() / 1048576.0)
                        + (disabledFile ? " · отключён" : ""));
                UiKit.loadIcon(ContentBrowserActivity.this, mPool, null, icon, disabledFile);
                LinearLayout buttons = new LinearLayout(ContentBrowserActivity.this);
                buttons.setOrientation(LinearLayout.VERTICAL);
                if (mType == ContentApi.Type.MOD) {
                    Button toggle = button(disabledFile ? "Включить" : "Отключить", UiKit.TAB_OFF);
                    toggle.setFocusable(false);
                    toggle.setOnClickListener(v -> toggleDisabled(f));
                    buttons.addView(toggle);
                }
                Button del = button("Удалить", UiKit.DANGER);
                del.setFocusable(false);
                del.setOnClickListener(v -> confirmDelete(f));
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (mType == ContentApi.Type.MOD) dLp.setMargins(0, dp(6), 0, 0);
                buttons.addView(del, dLp);
                row.addView(buttons);
            }
            return wrap;
        }
    }
}
