package com.tapstudio.tapa11y;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.widget.TextView;

/**
 * 动漫风描边标题：先按描边宽度把文字画一遍（只描边不填充），再按渐变/纯色填充。
 */
public class StrokeTextView extends TextView {

    private int strokeColor = 0xFFFFFFFF;
    private float strokeWidthPx = 0f;
    private int gradTop = 0;
    private int gradBottom = 0;
    private boolean useGradient = false;
    private Shader gradient;

    public StrokeTextView(Context c) {
        super(c);
    }

    public StrokeTextView(Context c, AttributeSet a) {
        super(c, a);
    }

    public StrokeTextView(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
    }

    /** 描边宽度用 dp，内部自己换算 */
    public void setStroke(float dp, int color) {
        this.strokeWidthPx = dp * getResources().getDisplayMetrics().density;
        this.strokeColor = color;
        invalidate();
    }

    /** 竖向渐变填充，更有动漫海报质感 */
    public void setGradient(int top, int bottom) {
        this.gradTop = top;
        this.gradBottom = bottom;
        this.useGradient = true;
        rebuildGradient();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        rebuildGradient();
    }

    private void rebuildGradient() {
        if (useGradient && getWidth() > 0 && getHeight() > 0) {
            gradient = new LinearGradient(0f, 0f, 0f, (float) getHeight(),
                    gradTop, gradBottom, Shader.TileMode.CLAMP);
        } else {
            gradient = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        TextPaint tp = getPaint();
        int oldColor = tp.getColor();
        Shader oldShader = tp.getShader();
        Paint.Style oldStyle = tp.getStyle();
        float oldStroke = tp.getStrokeWidth();

        if (strokeWidthPx > 0f) {
            tp.setShader(null);
            tp.setStyle(Paint.Style.STROKE);
            tp.setStrokeWidth(strokeWidthPx);
            tp.setColor(strokeColor);
            super.onDraw(canvas);
            tp.setStyle(oldStyle);
            tp.setStrokeWidth(oldStroke);
        }

        tp.setShader(gradient != null ? gradient : oldShader);
        tp.setColor(oldColor);
        super.onDraw(canvas);
        tp.setShader(oldShader);
    }
}
