/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package org.openftc.easyopencv;

import org.opencv.core.Mat;

/**
 * Package-private access bridge for wrapping [OpenCvPipeline] from other modules without modifying [OpenCvPipeline].
 */
public final class OpenCvPipelineBridge {
    private OpenCvPipelineBridge() {}

    public static Mat processFrameInternal(OpenCvPipeline pipeline, Mat input) {
        return pipeline.processFrameInternal(input);
    }
}
