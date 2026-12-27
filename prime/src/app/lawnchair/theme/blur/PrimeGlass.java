package app.lawnchair.theme.blur;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

import app.lawnchair.preferences.PreferenceManager;

/** Prime's original background stays in charge of shape, tint and opacity. */
public final class PrimeGlass {
    private PrimeGlass() {}

    public static GradientDrawable dockBackground(View host) {
        PreferenceManager prefs = PreferenceManager.getInstance(host.getContext());
        return prefs.getPrimeGlassEnabled().get() && prefs.getPrimeGlassDock().get()
                ? new DockBackground(host) : new GradientDrawable();
    }

    public static boolean drawFolderPreview(Canvas canvas, View host, Path path,
            int color, int alpha, Paint paint) {
        HomeBackdrop backdrop = HomeBackdrop.current();
        return backdrop != null && backdrop.getFolderPreviewEnabled()
                && draw(backdrop, canvas, host, path, color, alpha, paint);
    }

    private static boolean draw(HomeBackdrop backdrop, Canvas canvas, View host,
            Path path, int color, int alpha, Paint paint) {
        if (alpha <= 0 || !canvas.isHardwareAccelerated()) return false;
        if (!backdrop.isReady()) {
            if (host.isAttachedToWindow()) backdrop.awaitLoad(host);
            return false;
        }
        // Compose the blurred slice and tint as one layer so the existing per-surface
        // opacity remains the upper bound, including a fully transparent background.
        RectF bounds = new RectF();
        path.computeBounds(bounds, true);
        int save = alpha < 255 ? canvas.saveLayerAlpha(bounds, alpha) : canvas.save();
        int oldColor = paint.getColor();
        Paint.Style oldStyle = paint.getStyle();
        try {
            if (!backdrop.drawSlice(canvas, host, path)) return false;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(Math.round(255 * backdrop.getTintFraction()),
                    Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawPath(path, paint);
            return true;
        } finally {
            paint.setColor(oldColor);
            paint.setStyle(oldStyle);
            canvas.restoreToCount(save);
        }
    }

    private static final class DockBackground extends GradientDrawable {
        private final View host;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        DockBackground(View host) {
            this.host = host;
        }

        @Override public void draw(Canvas canvas) {
            HomeBackdrop backdrop = HomeBackdrop.current();
            if (backdrop != null && backdrop.getDockEnabled() && getColor() != null) {
                int color = getColor().getColorForState(getState(), getColor().getDefaultColor());
                int alpha = Color.alpha(color) * getAlpha() / 255;
                rect.set(getBounds());
                path.reset();
                float radius = Math.max(0, getCornerRadius());
                path.addRoundRect(rect, radius, radius, Path.Direction.CW);
                if (PrimeGlass.draw(backdrop, canvas, host, path, color, alpha, paint)) return;
            }
            super.draw(canvas);
        }
    }
}
