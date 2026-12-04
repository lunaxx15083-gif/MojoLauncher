package net.kdt.pojavlaunch.content;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.kdt.mcgui.MineButton;

import net.kdt.pojavlaunch.instances.Instance;
import net.kdt.pojavlaunch.instances.Instances;

/** Добавляет в настройки сборки кнопку «Контент: моды, текстуры, шейдеры». */
public final class ContentButton {
    private static final String TAG = "content_browser_button";

    private ContentButton() {}

    /** @param saveButton кнопка «Сохранить» из экрана настроек сборки; новая кнопка встанет над нижней панелью. */
    public static void attach(View saveButton) {
        if (saveButton == null || !(saveButton.getParent() instanceof ViewGroup)) return;
        ViewGroup bottomBar = (ViewGroup) saveButton.getParent();
        if (!(bottomBar.getParent() instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) bottomBar.getParent();
        if (root.findViewWithTag(TAG) != null) return; // уже добавлена

        Context ctx = saveButton.getContext();
        MineButton button = new MineButton(ctx);
        button.setTag(TAG);
        button.setText("Контент: моды, текстуры, шейдеры");
        button.setOnClickListener(v -> {
            Instance instance = Instances.loadSelectedInstance();
            if (instance == null) {
                Toast.makeText(ctx, "Сначала выбери сборку", Toast.LENGTH_LONG).show();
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
