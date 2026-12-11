package app.stylusctrl;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.google.android.material.color.MaterialColors;

/**
 * Four draggable cubic points. X is input pressure, Y is output. The end points sit on x = 0 and x = 1
 * and only move up and down. Points may go below 0 or above 1: the daemon clamps the output, so that
 * part of the curve is sent as 0 or as full pressure. The pen still touches there. See
 * docs/pressure-curve.md.
 */
public class CurveGraph extends View {
    public interface Listener {
        void onCurveChanged(float[] xy);
    }

    /** Lowest and highest Y a point can be dragged to. Output is clamped to 0..1. */
    public static final float MIN_Y = -0.5f;
    public static final float MAX_Y = 1.5f;
    private static final float GAP = 0.02f;
    private static final int SAMPLES = 96;

    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    /** The whole draggable range, MIN_Y..MAX_Y. */
    private final RectF plot = new RectF();
    /** The part that is actually sent, 0..1 on both axes. */
    private final RectF box = new RectF();
    private final float[] pts = new float[] {0f, 0f, 0.4f, 0.7f, 0.4f, 0.7f, 1f, 1f};
    private Listener listener;
    private int drag = -1;

    public CurveGraph(Context context, AttributeSet attrs) {
        super(context, attrs);
        int primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, 0xFF1B6B66);
        int outline = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline, 0xFF7D7670);
        int onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF1C1B1A);
        axisPaint.setStyle(Paint.Style.STROKE);
        axisPaint.setStrokeWidth(dp(1.5f));
        axisPaint.setColor(outline);
        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(dp(1));
        guidePaint.setColor(outline);
        guidePaint.setAlpha(120);
        bandPaint.setStyle(Paint.Style.FILL);
        bandPaint.setColor(outline);
        bandPaint.setAlpha(28);
        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(dp(3));
        curvePaint.setStrokeCap(Paint.Cap.ROUND);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);
        curvePaint.setColor(primary);
        rawPaint.setStyle(Paint.Style.STROKE);
        rawPaint.setStrokeWidth(dp(1.5f));
        rawPaint.setColor(primary);
        rawPaint.setAlpha(140);
        rawPaint.setPathEffect(new DashPathEffect(new float[] {dp(5), dp(4)}, 0));
        handlePaint.setColor(primary);
        labelPaint.setColor(onSurface);
        labelPaint.setTextSize(dp(13));
        bandLabelPaint.setColor(onSurface);
        bandLabelPaint.setAlpha(150);
        bandLabelPaint.setTextSize(dp(11));
        bandLabelPaint.setTextAlign(Paint.Align.RIGHT);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setPoints(float[] xy) {
        if (xy == null || xy.length < 8) return;
        System.arraycopy(xy, 0, pts, 0, 8);
        invalidate();
    }

    public float[] getPoints() {
        return pts.clone();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        layoutPlot();
        canvas.drawText(getContext().getString(R.string.curve_light), plot.left, getHeight() - dp(6), labelPaint);
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(getContext().getString(R.string.curve_heavy), plot.right, getHeight() - dp(6), labelPaint);
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(getContext().getString(R.string.curve_output), plot.left, plot.top - dp(8), labelPaint);

        canvas.drawRect(plot.left, box.bottom, plot.right, plot.bottom, bandPaint);
        canvas.drawRect(plot.left, plot.top, plot.right, box.top, bandPaint);
        float pad = dp(6);
        canvas.drawText(getContext().getString(R.string.curve_band_low), plot.right - pad,
                plot.bottom - pad, bandLabelPaint);
        canvas.drawText(getContext().getString(R.string.curve_band_high), plot.right - pad,
                plot.top + pad + bandLabelPaint.getTextSize(), bandLabelPaint);

        canvas.drawLine(box.left, box.top, box.right, box.top, guidePaint);
        canvas.drawLine(box.left, box.bottom, box.right, box.top, guidePaint);
        canvas.drawLine(plot.left, box.bottom, plot.right, box.bottom, axisPaint);
        canvas.drawLine(plot.left, plot.bottom, plot.left, plot.top, axisPaint);

        // What the curve would be without clamping.
        path.reset();
        path.moveTo(plotX(pts[0]), plotY(pts[1]));
        path.cubicTo(plotX(pts[2]), plotY(pts[3]), plotX(pts[4]), plotY(pts[5]), plotX(pts[6]), plotY(pts[7]));
        canvas.drawPath(path, rawPaint);

        // What the daemon sends: the same curve, clamped to 0..1.
        path.reset();
        for (int i = 0; i <= SAMPLES; i++) {
            float s = i / (float) SAMPLES;
            float x = plotX(bezier(s, pts[0], pts[2], pts[4], pts[6]));
            float y = plotY(clamp(bezier(s, pts[1], pts[3], pts[5], pts[7]), 0f, 1f));
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        canvas.drawPath(path, curvePaint);

        for (int i = 0; i < 4; i++) {
            canvas.drawCircle(plotX(pts[i * 2]), plotY(pts[i * 2 + 1]), dp(i == 0 || i == 3 ? 9 : 7), handlePaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        layoutPlot();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            getParent().requestDisallowInterceptTouchEvent(true);
            drag = hit(event.getX(), event.getY());
            if (drag < 0) return false;
            move(event.getX(), event.getY());
            return true;
        }
        if (drag < 0) return false;
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            move(event.getX(), event.getY());
            if (action == MotionEvent.ACTION_UP) {
                drag = -1;
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            drag = -1;
            getParent().requestDisallowInterceptTouchEvent(false);
            return true;
        }
        return false;
    }

    private void move(float x, float y) {
        float nx = clamp((x - plot.left) / plot.width(), 0f, 1f);
        float ny = clamp(MIN_Y + (plot.bottom - y) / plot.height() * (MAX_Y - MIN_Y), MIN_Y, MAX_Y);
        if (drag == 0) nx = 0f;
        else if (drag == 3) nx = 1f;
        else {
            float min = pts[(drag - 1) * 2] + GAP;
            float max = pts[(drag + 1) * 2] - GAP;
            if (max < min) max = min;
            nx = clamp(nx, min, max);
        }
        pts[drag * 2] = nx;
        pts[drag * 2 + 1] = ny;
        if (listener != null) listener.onCurveChanged(getPoints());
        invalidate();
    }

    private int hit(float x, float y) {
        float slop = dp(28);
        for (int i = 3; i >= 0; i--) {
            float hx = plotX(pts[i * 2]);
            float hy = plotY(pts[i * 2 + 1]);
            if (Math.hypot(x - hx, y - hy) <= slop) return i;
        }
        return -1;
    }

    /** The output box keeps a width between 1 and 1.6 times its height. Bands above and below hold the clamped range. */
    private void layoutPlot() {
        float left = getPaddingLeft() + dp(12);
        float right = getWidth() - getPaddingRight() - dp(12);
        float top = getPaddingTop() + dp(28);
        float bottom = getHeight() - getPaddingBottom() - dp(28);
        float span = MAX_Y - MIN_Y;
        float unit = Math.min((bottom - top) / span, right - left);
        float width = Math.min(right - left, unit * 1.6f);
        float height = unit * span;
        float cx = (left + right) / 2f;
        float cy = (top + bottom) / 2f;
        plot.set(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f);
        box.set(plot.left, plotY(1f), plot.right, plotY(0f));
    }

    private float plotX(float t) {
        return plot.left + plot.width() * t;
    }

    private float plotY(float t) {
        return plot.bottom - plot.height() * (t - MIN_Y) / (MAX_Y - MIN_Y);
    }

    static float bezier(float s, float p0, float p1, float p2, float p3) {
        float t = 1f - s;
        return t * t * t * p0 + 3 * t * t * s * p1 + 3 * t * s * s * p2 + s * s * s * p3;
    }

    /**
     * Inputs where the clamped output is 0 from the start, and where it stays at 1 to the end.
     * Returns {zeroUntil, fullFrom, outAtZero, outAtOne}. zeroUntil is 0 when the lightest touch
     * already sends something, and fullFrom is 1 when only a full press reaches the top.
     */
    static float[] summary(float[] xy) {
        float zeroUntil = 0f;
        float fullFrom = 1f;
        boolean zero = xy[1] <= 0f;
        for (int i = 0; i <= SAMPLES * 2; i++) {
            float s = i / (float) (SAMPLES * 2);
            float x = bezier(s, xy[0], xy[2], xy[4], xy[6]);
            float y = bezier(s, xy[1], xy[3], xy[5], xy[7]);
            if (zero && y <= 0f) zeroUntil = x;
            else zero = false;
        }
        boolean full = xy[7] >= 1f;
        for (int i = SAMPLES * 2; i >= 0; i--) {
            float s = i / (float) (SAMPLES * 2);
            float x = bezier(s, xy[0], xy[2], xy[4], xy[6]);
            float y = bezier(s, xy[1], xy[3], xy[5], xy[7]);
            if (full && y >= 1f) fullFrom = x;
            else full = false;
        }
        return new float[] {zeroUntil, fullFrom, clamp(xy[1], 0f, 1f), clamp(xy[7], 0f, 1f)};
    }

    /**
     * Turns the old form, whose end points sat at the deadzone and the ceiling with flat runs
     * outside them, into end points on x = 0 and x = 1. Each end is extended along its own
     * tangent. A straight line comes out exactly the same. A bent curve comes out close.
     */
    static float[] pinEnds(float[] xy) {
        float[] out = xy.clone();
        float x0 = xy[0];
        float x3 = xy[6];
        if (x0 > 0f) {
            float slope = slope(xy[0], xy[1], xy, 1, 1);
            out[0] = 0f;
            out[1] = clamp(xy[1] - slope * x0, MIN_Y, MAX_Y);
        }
        if (x3 < 1f) {
            float slope = slope(xy[6], xy[7], xy, 2, -1);
            out[6] = 1f;
            out[7] = clamp(xy[7] + slope * (1f - x3), MIN_Y, MAX_Y);
        }
        out[2] = clamp(out[2], GAP, 1f - 2 * GAP);
        out[4] = clamp(out[4], out[2] + GAP, 1f - GAP);
        for (int i = 1; i < 8; i += 2) out[i] = clamp(out[i], MIN_Y, MAX_Y);
        return out;
    }

    /** Slope from an end point toward the nearest other point that is not straight above it. */
    private static float slope(float ex, float ey, float[] xy, int first, int step) {
        for (int i = first; i >= 0 && i < 4; i += step) {
            float dx = xy[i * 2] - ex;
            if (Math.abs(dx) > 1e-4f) return (xy[i * 2 + 1] - ey) / dx;
        }
        return 0f;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
