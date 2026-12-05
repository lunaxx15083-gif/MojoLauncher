package git.artdeell.mojo.content;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Экран одного мода (или текстур, шейдеров): автор, описание, выбор версии внизу. */
public class ContentDetailActivity extends Activity {
    private static final String X_ID = "projectId", X_TYPE = "type", X_DIR = "gameDir", X_MC = "mc",
            X_LOADER = "loader", X_TITLE = "title", X_AUTHOR = "author", X_ICON = "icon";

    static void start(Context ctx, ContentApi.Project p, ContentApi.Type type, File gameDir, ContentApi.Target t) {
        Intent i = new Intent(ctx, ContentDetailActivity.class);
        i.putExtra(X_ID, p.id);
        i.putExtra(X_TYPE, type.name());
        i.putExtra(X_DIR, gameDir.getAbsolutePath());
        i.putExtra(X_MC, t.mcVersion);
        i.putExtra(X_LOADER, t.loader);
        i.putExtra(X_TITLE, p.title);
        i.putExtra(X_AUTHOR, p.author);
        i.putExtra(X_ICON, p.iconUrl);
        ctx.startActivity(i);
    }

    private final ExecutorService mPool = Executors.newFixedThreadPool(2);

    private String mProjectId;
    private ContentApi.Type mType;
    private ContentApi.Target mTarget = new ContentApi.Target();
    private File mGameDir;

    private List<JSONObject> mVersions = new ArrayList<>();
    private JSONObject mSelected;
    private Map<String, ContentApi.Installed> mInstalledAll = new java.util.HashMap<>();

    private TextView mTitle, mAuthor, mStats, mDesc, mBody, mDeps;
    private Button mBodyToggle, mAction;
    private ImageView mIcon;
    private Spinner mSpinner;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        String dir = in.getStringExtra(X_DIR);
        mProjectId = in.getStringExtra(X_ID);
        if (dir == null || mProjectId == null) {
            finish();
            return;
        }
        mGameDir = new File(dir);
        try {
            mType = ContentApi.Type.valueOf(in.getStringExtra(X_TYPE));
        } catch (Exception e) {
            mType = ContentApi.Type.MOD;
        }
        mTarget.mcVersion = in.getStringExtra(X_MC) == null ? "" : in.getStringExtra(X_MC);
        mTarget.loader = in.getStringExtra(X_LOADER) == null ? "" : in.getStringExtra(X_LOADER);
        setContentView(buildUi());

        mTitle.setText(in.getStringExtra(X_TITLE));
        String author = in.getStringExtra(X_AUTHOR);
        mAuthor.setText(author == null || author.isEmpty() ? "" : "от " + author);
        UiKit.loadIcon(this, mPool, in.getStringExtra(X_ICON), mIcon, false);
        loadAll();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mPool.shutdownNow();
    }

    private int dp(int v) {
        return UiKit.dp(this, v);
    }

    private TextView text(int color, int sizeSp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextColor(color);
        tv.setTextSize(sizeSp);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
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

        Button back = UiKit.button(this, "← Назад", UiKit.TAB_OFF);
        back.setOnClickListener(v -> finish());
        root.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(12), 0, dp(12));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // шапка
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        mIcon = new ImageView(this);
        head.addView(mIcon, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        mTitle = text(UiKit.TEXT, 20, true);
        mAuthor = text(UiKit.MUTED, 14, false);
        mStats = text(UiKit.MUTED, 12, false);
        names.addView(mTitle);
        names.addView(mAuthor);
        names.addView(mStats);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nLp.setMargins(dp(14), 0, 0, 0);
        head.addView(names, nLp);
        content.addView(head);

        // описание
        mDesc = text(UiKit.TEXT, 15, false);
        mDesc.setPadding(0, dp(16), 0, 0);
        content.addView(mDesc);
        mBodyToggle = UiKit.button(this, "Читать полностью", UiKit.TAB_OFF);
        mBodyToggle.setVisibility(View.GONE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.setMargins(0, dp(10), 0, 0);
        content.addView(mBodyToggle, tLp);
        mBody = text(UiKit.MUTED, 14, false);
        mBody.setPadding(0, dp(10), 0, 0);
        mBody.setVisibility(View.GONE);
        content.addView(mBody);
        mBodyToggle.setOnClickListener(v -> {
            boolean show = mBody.getVisibility() != View.VISIBLE;
            mBody.setVisibility(show ? View.VISIBLE : View.GONE);
            mBodyToggle.setText(show ? "Свернуть" : "Читать полностью");
        });

        // зависимости
        if (mType == ContentApi.Type.MOD) {
            TextView depsTitle = text(UiKit.TEXT, 16, true);
            depsTitle.setText("Нужно для работы");
            depsTitle.setPadding(0, dp(20), 0, dp(6));
            content.addView(depsTitle);
            mDeps = text(UiKit.MUTED, 14, false);
            mDeps.setText("Загрузка…");
            content.addView(mDeps);
        }

        // нижняя панель: выбор версии и кнопка
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        mSpinner = new Spinner(this);
        mSpinner.setBackground(UiKit.round(this, UiKit.CARD, 12));
        mSpinner.setPadding(dp(8), dp(8), dp(8), dp(8));
        mSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < mVersions.size()) {
                    mSelected = mVersions.get(position);
                    updateAction();
                    loadDeps();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        bottom.addView(mSpinner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        mAction = UiKit.button(this, "Установить", UiKit.GREEN);
        mAction.setEnabled(false);
        mAction.setOnClickListener(v -> InstallFlow.start(this, mPool, mType, mTarget, mGameDir, mProjectId, mSelected, this::refreshInstalled));
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.setMargins(dp(8), 0, 0, 0);
        bottom.addView(mAction, aLp);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.setMargins(0, dp(8), 0, 0);
        root.addView(bottom, bLp);
        return root;
    }

    // ---------- данные ----------

    private void execute(Runnable r) {
        try {
            mPool.execute(r);
        } catch (RejectedExecutionException ignored) {
            // экран закрыт
        }
    }

    private void loadAll() {
        execute(() -> {
            try {
                ContentApi.Details d = ContentApi.details(mProjectId);
                List<JSONObject> versions = ContentApi.allVersions(mProjectId, mType, mTarget);
                Map<String, ContentApi.Installed> inst = ContentApi.installedIn(new File(mGameDir, mType.folder));
                runOnUiThread(() -> {
                    if (!isDestroyed()) bind(d, versions, inst);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    mDesc.setText("Не удалось загрузить данные: " + e.getMessage());
                    if (mDeps != null) mDeps.setText("");
                });
            }
        });
    }

    private static String side(String s) {
        if ("required".equals(s)) return "нужен";
        if ("optional".equals(s)) return "необязательно";
        if ("unsupported".equals(s)) return "не нужен";
        return "?";
    }

    private static String versionKind(String t) {
        if ("release".equals(t)) return "стабильная";
        if ("beta".equals(t)) return "бета";
        if ("alpha".equals(t)) return "альфа";
        return t;
    }

    private void bind(ContentApi.Details d, List<JSONObject> versions, Map<String, ContentApi.Installed> inst) {
        if (!d.title.isEmpty()) mTitle.setText(d.title);
        if (!d.author.isEmpty()) mAuthor.setText("от " + d.author);
        String stats = "Скачиваний: " + java.text.NumberFormat.getInstance().format(d.downloads);
        if (mType == ContentApi.Type.MOD) {
            stats += "\nКлиент: " + side(d.clientSide) + " · Сервер: " + side(d.serverSide);
        }
        mStats.setText(stats);
        mDesc.setText(d.description);
        String full = ContentApi.plainText(d.body);
        if (!full.isEmpty() && !full.equals(d.description)) {
            mBody.setText(full);
            mBodyToggle.setVisibility(View.VISIBLE);
        }

        mVersions = versions;
        mInstalledAll = inst;
        if (versions.isEmpty()) {
            mSelected = null;
            mAction.setEnabled(false);
            mAction.setText("Нет версий");
            mAction.setBackground(UiKit.round(this, UiKit.TAB_OFF, 12));
            if (mDeps != null) mDeps.setText("Для " + mTarget.describe() + " версий нет.");
            return;
        }
        List<String> labels = new ArrayList<>();
        for (JSONObject v : versions) {
            labels.add(v.optString("version_number", "?") + " · " + versionKind(v.optString("version_type")));
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mSpinner.setAdapter(adapter);

        // по умолчанию: установленная версия, а если мода нет, то последняя стабильная
        int index = versions.indexOf(ContentApi.bestVersion(versions));
        ContentApi.Installed cur = inst.get(mProjectId);
        if (cur != null) {
            for (int i = 0; i < versions.size(); i++) {
                if (cur.versionId.equals(versions.get(i).optString("id"))) index = i;
            }
        }
        mSpinner.setSelection(Math.max(index, 0));
    }

    private void updateAction() {
        ContentApi.Installed cur = mInstalledAll.get(mProjectId);
        boolean same = cur != null && mSelected != null && cur.versionId.equals(mSelected.optString("id"));
        mAction.setEnabled(mSelected != null && !same);
        if (same) {
            mAction.setText("Установлена");
            mAction.setBackground(UiKit.round(this, UiKit.TAB_OFF, 12));
        } else if (cur != null) {
            mAction.setText("Заменить на эту версию");
            mAction.setBackground(UiKit.round(this, UiKit.GREEN, 12));
        } else {
            mAction.setText("Установить");
            mAction.setBackground(UiKit.round(this, UiKit.GREEN, 12));
        }
    }

    private void loadDeps() {
        if (mDeps == null || mSelected == null) return;
        final JSONObject version = mSelected;
        final List<String> ids = ContentApi.requiredDependencies(version);
        if (ids.isEmpty()) {
            mDeps.setText("Ничего дополнительного не требуется");
            return;
        }
        mDeps.setText("Загрузка…");
        execute(() -> {
            Map<String, String> names = ContentApi.projectTitles(ids);
            StringBuilder sb = new StringBuilder();
            for (String id : ids) {
                String n = names.get(id);
                sb.append("• ").append(n == null ? id : n).append(" — ")
                        .append(mInstalledAll.containsKey(id) ? "уже установлен" : "будет скачан").append('\n');
            }
            runOnUiThread(() -> {
                if (!isDestroyed() && version == mSelected) mDeps.setText(sb.toString().trim());
            });
        });
    }

    /** После установки: заново смотрим, что стоит в папке. */
    private void refreshInstalled() {
        execute(() -> {
            Map<String, ContentApi.Installed> inst = ContentApi.installedIn(new File(mGameDir, mType.folder));
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                mInstalledAll = inst;
                updateAction();
                loadDeps();
            });
        });
    }
}
