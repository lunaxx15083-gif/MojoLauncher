package git.artdeell.mojo.content;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.LruCache;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;

/** Общие цвета и мелкие помощники для экранов каталога контента. */
final class UiKit {
    static final int BG = 0xFF14181D, CARD = 0xFF1E252C, CARD_OFF = 0xFF191E23, GREEN = 0xFF2E8B57,
            TAB_OFF = 0xFF2A333C, TEXT = 0xFFFFFFFF, MUTED = 0xFF9AA5B1, DANGER = 0xFFB3453D;

    private static final LruCache<String, Bitmap> ICONS = new LruCache<>(80);

    private UiKit() {}

    static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable round(Context c, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static Button button(Context c, String text, int color) {
        Button bt = new Button(c);
        bt.setText(text);
        bt.setAllCaps(false);
        bt.setTextColor(TEXT);
        bt.setTextSize(14);
        bt.setTypeface(Typeface.DEFAULT_BOLD);
        bt.setBackground(round(c, color, 12));
        bt.setMinHeight(0);
        bt.setMinimumHeight(0);
        bt.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        return bt;
    }

    /** Категории Modrinth, которые показываются как фильтры. Пары: подпись и категория (через запятую = «или»). */
    static String[][] categories(ContentApi.Type type) {
        switch (type) {
            case RESOURCEPACK:
                return new String[][]{{"Все", ""}, {"Реализм", "realistic"}, {"Простые", "simplistic"},
                        {"Ванильные", "vanilla-like"}, {"Бой", "combat"}, {"Тематические", "themed"},
                        {"Украшения", "decoration"}, {"Твики", "tweaks"}, {"Утилиты", "utility"}};
            case SHADER:
                return new String[][]{{"Все", ""}, {"Лёгкие для слабых телефонов", "potato,low"}, {"Реализм", "realistic"},
                        {"Мультяшные", "cartoon"}, {"Фэнтези", "fantasy"}, {"Ванильные", "vanilla-like"}};
            default:
                return new String[][]{{"Все", ""}, {"Оптимизация", "optimization"}, {"Оружие и снаряжение", "equipment"},
                        {"Транспорт и машины", "transportation"}, {"Технологии", "technology"}, {"Магия", "magic"},
                        {"Мобы", "mobs"}, {"Генерация мира", "worldgen"}, {"Декор", "decoration"},
                        {"Приключения", "adventure"}, {"Еда", "food"}, {"Хранилище", "storage"},
                        {"Утилиты", "utility"}, {"Библиотеки", "library"}};
        }
    }

    static void loadIcon(Context c, ExecutorService pool, String url, ImageView view, boolean dim) {
        view.setTag(url);
        view.setAlpha(dim ? 0.45f : 1f);
        view.setImageDrawable(round(c, TAB_OFF, 10));
        if (url == null) return;
        Bitmap cached = ICONS.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        try {
            pool.execute(() -> {
                try {
                    HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                    con.setRequestProperty("User-Agent", "MojoLauncherFork/1.0");
                    con.setConnectTimeout(10000);
                    con.setReadTimeout(15000);
                    try (InputStream in = con.getInputStream()) {
                        Bitmap raw = BitmapFactory.decodeStream(in);
                        if (raw == null) return;
                        Bitmap small = Bitmap.createScaledBitmap(raw, 96, 96, true);
                        ICONS.put(url, small);
                        view.post(() -> {
                            if (url.equals(view.getTag())) view.setImageBitmap(small);
                        });
                    }
                } catch (Exception ignored) {
                    // без иконки тоже нормально
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // экран уже закрыт
        }
    }
}
