package ai.yunbuilds.minitoo.printer;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * 预览缩略图：宽度跟着卡片走，高度按 160×128 的 5:4 自动算，
 * 图片再也不会被拉扁。
 */
final class ScreenThumb extends ImageView {

    public ScreenThumb(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        // 宽度吃满卡片，高度按 160:128 算，比例恒为 1.25，绝不留白也绝不压扁
        int width = MeasureSpec.getSize(widthSpec);
        int height = Math.round(width * Screen.H / (float) Screen.W);
        // 高上限：超了就等比缩宽度，比例永远是 5:4
        int cap = Math.round(getResources().getDisplayMetrics().density * 40f);
        if (height > cap) {
            height = cap;
            width = Math.round(height * Screen.W / (float) Screen.H);
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
}
