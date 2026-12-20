/*
 * Copyright (c) 2021 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.pipeline;

import org.deltacv.visionbench.pipeline.FrameContext;
import org.deltacv.visionbench.pipeline.VisionBenchPipeline;
import org.jetbrains.skia.Color;
import org.jetbrains.skia.Font;
import org.jetbrains.skia.Paint;
import org.jetbrains.skia.PaintMode;
import org.jetbrains.skia.Rect;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

public class DefaultPipeline extends VisionBenchPipeline {

    public int blur = 0;

    private final Paint boxPaint;
    private final Paint textPaint;
    private final Font font;

    public DefaultPipeline() {
        textPaint = new Paint();
        textPaint.setColor(Color.WHITE);

        boxPaint = new Paint();
        boxPaint.setColor(Color.BLACK);
        boxPaint.setMode(PaintMode.FILL);

        font = new Font(Typefaces.DEFAULT, 30f);
    }

    @Override
    public Mat process(Mat input, FrameContext ctx) {
        if (blur > 0 && blur % 2 == 1) {
            Imgproc.GaussianBlur(input, input, new Size(blur, blur), 0);
        } else if (blur > 0) {
            Imgproc.GaussianBlur(input, input, new Size(blur + 1, blur + 1), 0);
        }

        ctx.overlay(drawCtx -> {
            drawCtx.canvas.drawRect(Rect.makeXYWH(0f, 0f, 345f, 45f), boxPaint);
            drawCtx.canvas.drawString("Default pipeline selected", 5f, 33f, font, textPaint);
        });

        return input;
    }

}
