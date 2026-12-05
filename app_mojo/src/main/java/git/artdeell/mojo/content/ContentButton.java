package git.artdeell.mojo.content;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.kdt.mcgui.MineButton;

import git.artdeell.mojo.instances.Instance;

/** Добавляет в настройки сборки кнопку «Контент: моды, текстуры, шейдеры». */
public final class ContentButton {
    private static final String TAG = "content_browser_button";

    /** Источник редактируемой сборки (берётся в момент нажатия). */
    public interface InstanceSource {
        Instance get();
    }

    private ContentButton() {}

    /** @param saveButton кнопка «Сохранить»; новая кнопка встанет над нижней панелью с ней. */
    public static void attach(View saveButton, InstanceSource source) {
        if (saveButton == null || !(saveButton.getParent() instanceof ViewGroup)) return;
        ViewGroup bottomBar = (ViewGroup) saveButton.getParent();
        if (!(bottomBar.getParent() instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) bottomBar.getParent();
        if (root.findViewWithTag(TAG) != null) return;

        Context ctx = saveButton.getContext();
        MineButton button = new MineButton(ctx);
        button.setTag(TAG);
        button.setText("Контент: моды, текстуры, шейдеры");
        button.setOnClickListener(v -> {
            Instance instance = source.get();
            if (instance == null) {
                Toast.makeText(ctx, "Сначала сохрани сборку", Toast.LENGTH_LONG).show();
                return;
            }
            ContentBrowserActivity.start(ctx, instance.getGameDirectory().getAbsolutePath(), instance.versionId);
        });

        int side = bottomBar.getPaddingLeft();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(side, (int) (8 * ctx.getResources().getDisplayMetrics().density), side, 0);
        root.addView(button, root.indexOfChild(bottomBar), lp);
    }
}
