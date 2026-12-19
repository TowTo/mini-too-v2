package ai.yunbuilds.minitoo.printer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 近 5 分钟上屏数据量波形。
 * 横轴固定为时间窗口，画面静止时右侧就空着，一眼能看出多久没推过。
 */
final class WaveView extends View {

    private static final long WINDOW = 5L * 60L * 1000L;
    private static final int PEAK = 4350;

    private static final int BG = 0xFF0F1B2C;
    private static final int GRID = 0xFF1B2A40;
    private static final int CURVE = 0xFF70D9ED;
    private static final int BUDGET = 0xFF3E5470;
    private static final int DOT = 0xFF6FE8B9;

    private final Paint fill = new Paint();
    private final Paint stroke = new Paint();
    private final Paint grid = new Paint();
    private final Path path = new Path();
    private final RectF body = new RectF();

    private List<ScreenService.Sample> samples = new ArrayList<>();

    WaveView(Context context, AttributeSet attrs) {
        super(context, attrs);
        fill.setStyle(Paint.Style.FILL);
        fill.setAntiAlias(false);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f);
        stroke.setAntiAlias(false);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(1f);
        grid.setAntiAlias(false);
    }

    void setSamples(List<ScreenService.Sample> data) {
        samples = data == null ? new ArrayList<ScreenService.Sample>() : data;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        fill.setColor(BG);
        canvas.drawRect(0f, 0f, width, height, fill);

        float padTop = 6f;
        float padBottom = 6f;
        body.set(1f, padTop, width - 1f, height - padBottom);

        // 四等分横线 + 每分钟一条竖线
        grid.setColor(GRID);
        for (int step = 0; step <= 4; step++) {
            float y = body.top + body.height() * step / 4f;
            canvas.drawLine(body.left, y, body.right, y, grid);
        }
        for (int step = 0; step <= 5; step++) {
            float x = body.left + body.width() * step / 5f;
            canvas.drawLine(x, body.top, x, body.bottom, grid);
        }

        // 4350 字节预算线，贴着顶部，越过就说明画质要降档
        grid.setColor(BUDGET);
        canvas.drawLine(body.left, body.top, body.right, body.top, grid);

        long now = System.currentTimeMillis();
        long start = now - WINDOW;
        path.reset();
        float lastX = -1f;
        float lastY = -1f;
        for (int index = 0; index < samples.size(); index++) {
            ScreenService.Sample sample = samples.get(index);
            if (sample.at < start) {
                continue;
            }
            float x = body.left + body.width() * (sample.at - start) / (float) WINDOW;
            float ratio = Math.min(1f, sample.bytes / (float) PEAK);
            float y = body.bottom - body.height() * ratio;
            if (lastX < 0f) {
                path.moveTo(x, y);
            } else {
                // 折线保持像素风，不用曲线
                path.lineTo(x, y);
            }
            lastX = x;
            lastY = y;
        }

        if (lastX >= 0f) {
            stroke.setColor(CURVE);
            canvas.drawPath(path, stroke);
            fill.setColor(DOT);
            canvas.drawRect(lastX - 1.5f, lastY - 1.5f, lastX + 1.5f, lastY + 1.5f, fill);
        }
    }
}
