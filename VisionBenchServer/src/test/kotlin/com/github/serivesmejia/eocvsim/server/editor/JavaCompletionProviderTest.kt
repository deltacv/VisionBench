/*
 * Copyright (c) 2026 Sebastian Erives
 * Licensed under the MIT License.
 */

package com.github.serivesmejia.eocvsim.server.editor

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import java.nio.file.Files

class JavaCompletionProviderTest : StringSpec({

    val samplePipeline = """
        package org.firstinspires.ftc.teamcode;

        import org.opencv.calib3d.Calib3d;
        import org.opencv.core.Mat;
        import org.opencv.core.Point;
        import org.opencv.imgproc.Imgproc;
        import org.openftc.easyopencv.OpenCvPipeline;
        import java.util.ArrayList;

        public class AprilTagDetectionPipeline extends OpenCvPipeline {
            private Mat grey = new Mat();
            Mat cameraMatrix;
            private ArrayList<String> detections = new ArrayList<>();

            @Override
            public Mat processFrame(Mat input) {
                Pose pose = poseFromTrapezoid(new Point[0], cameraMatrix, 0.16, 0.16);
                pose.
                return input;
            }

            void constructMatrix() {
            }

            Pose poseFromTrapezoid(Point[] points, Mat cameraMatrix, double tagsizeX, double tagsizeY) {
                return new Pose();
            }

            class Pose {
                Mat rvec;
                Mat tvec;

                public Pose() {
                    rvec = new Mat();
                    tvec = new Mat();
                }

                void reset() {
                    rvec.release();
                }
            }
        }
    """.trimIndent()

    fun lineAndColAfter(source: String, marker: String): Pair<Int, Int> {
        val idx = source.indexOf(marker)
        require(idx >= 0) { "Marker not found: $marker" }
        val before = source.substring(0, idx + marker.length)
        val line = before.count { it == '\n' } + 1
        val lastNl = before.lastIndexOf('\n')
        val col = if (lastNl < 0) before.length + 1 else before.length - lastNl
        return line to col
    }

    "completes package-private fields of inner class Pose on local variable pose." {
        val (line, col) = lineAndColAfter(samplePipeline, "pose.")
        val items = JavaCompletionProvider.complete(samplePipeline, line, col)
        val labels = items.map { it.label }

        labels shouldContain "rvec"
        labels shouldContain "tvec"
    }

    "completes fields inside inner class Pose method" {
        val (line, col) = lineAndColAfter(samplePipeline, "rvec.release();\n")
        val items = JavaCompletionProvider.complete(samplePipeline, line, col)
        val labels = items.map { it.label }

        labels shouldContain "rvec"
        labels shouldContain "tvec"
    }

    "completes package-private methods, local vars, and dynamic overrides inside processFrame" {
        val src = samplePipeline.replace("pose.\n", "co\n")
        val (line, col) = lineAndColAfter(src, "        co")
        val items = JavaCompletionProvider.complete(src, line, col)
        val labels = items.map { it.label }

        labels shouldContain "constructMatrix()"

        val (lineAll, colAll) = lineAndColAfter(samplePipeline.replace("pose.\n", "\n"), "cameraMatrix, 0.16, 0.16);\n")
        val allItems = JavaCompletionProvider.complete(samplePipeline.replace("pose.\n", "\n"), lineAll, colAll)
        val allLabels = allItems.map { it.label }

        allLabels shouldContain "pose"
        allLabels shouldContain "grey"
        allLabels shouldContain "detections"
        allLabels shouldContain "poseFromTrapezoid(Point[],Mat,double,double)"
        allLabels shouldContain "processFrame (override)"
        allLabels shouldContain "init (override)"
    }

    "completes static OpenCV methods on Imgproc. and Calib3d." {
        val srcImgproc = samplePipeline.replace("pose.\n", "Imgproc.cvt\n")
        val (l1, c1) = lineAndColAfter(srcImgproc, "Imgproc.cvt")
        val imgprocItems = JavaCompletionProvider.complete(srcImgproc, l1, c1)
        imgprocItems.any { it.label.startsWith("cvtColor(") } shouldBe true

        val srcCalib = samplePipeline.replace("pose.\n", "Calib3d.solve\n")
        val (l2, c2) = lineAndColAfter(srcCalib, "Calib3d.solve")
        val calibItems = JavaCompletionProvider.complete(srcCalib, l2, c2)
        calibItems.any { it.label.startsWith("solvePnP(") } shouldBe true
    }

    "completes inner class Pose and classpath classes without hardcoded lists" {
        val srcPose = samplePipeline.replace("pose.\n", "Po\n")
        val (l1, c1) = lineAndColAfter(srcPose, "        Po")
        val poseItems = JavaCompletionProvider.complete(srcPose, l1, c1)
        poseItems.any { it.label == "Pose" } shouldBe true

        val srcCalib = samplePipeline.replace("pose.\n", "Calib3\n")
        val (l2, c2) = lineAndColAfter(srcCalib, "        Calib3")
        val calibItems = JavaCompletionProvider.complete(srcCalib, l2, c2)
        val calibItem = calibItems.first { it.label == "Calib3d" }
        calibItem.importText shouldBe null

        val srcScalar = samplePipeline.replace("pose.\n", "Scala\n")
        val (l3, c3) = lineAndColAfter(srcScalar, "        Scala")
        val scalarItems = JavaCompletionProvider.complete(srcScalar, l3, c3)
        val scalarItem = scalarItems.first { it.label == "Scalar" }
        scalarItem.importText shouldBe "import org.opencv.core.Scalar;\n"
        scalarItem.importLine shouldBe 9
    }

    "completes classes and members across other Java files in the same workspace" {
        val tempDir = Files.createTempDirectory("vb_editor_ws_test").toFile()
        try {
            val pkgDir = tempDir.resolve("org/firstinspires/ftc/teamcode").apply { mkdirs() }
            pkgDir.resolve("PoseHelper.java").writeText(
                """
                package org.firstinspires.ftc.teamcode;
                public class PoseHelper {
                    public double tagSize = 0.166;
                    public String formatPose(double x, double y) {
                        return x + "," + y;
                    }
                }
                """.trimIndent()
            )
            val mainSrc = """
                package org.firstinspires.ftc.teamcode;
                public class MainPipeline {
                    PoseHelper helper = new PoseHelper();
                    void run() {
                        helper.
                    }
                }
            """.trimIndent()
            val (l1, c1) = lineAndColAfter(mainSrc, "helper.")
            val memberItems = JavaCompletionProvider.complete(
                content = mainSrc,
                line = l1,
                column = c1,
                workspaceDir = tempDir,
                filePath = "org/firstinspires/ftc/teamcode/MainPipeline.java"
            )
            val memberLabels = memberItems.map { it.label }
            memberLabels shouldContain "tagSize"
            memberLabels.any { it.startsWith("formatPose(") } shouldBe true

            val classSrc = mainSrc.replace("helper.\n", "PoseHel\n")
            val (l2, c2) = lineAndColAfter(classSrc, "PoseHel")
            val classItems = JavaCompletionProvider.complete(
                content = classSrc,
                line = l2,
                column = c2,
                workspaceDir = tempDir,
                filePath = "org/firstinspires/ftc/teamcode/MainPipeline.java"
            )
            classItems.any { it.label == "PoseHelper" } shouldBe true
        } finally {
            tempDir.deleteRecursively()
        }
    }
})
