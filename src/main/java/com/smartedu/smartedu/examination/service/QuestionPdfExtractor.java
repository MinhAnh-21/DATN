package com.smartedu.smartedu.examination.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetGraphicsStateParameters;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Đọc tệp PDF đề thi: lấy chữ theo đúng thứ tự dòng và chèn hình ảnh vào đúng vị trí
 * dưới dạng thẻ {@code [img:<tên tệp>.png]} trên một dòng riêng.
 * Thẻ này được lưu cùng nội dung câu hỏi và được {@link QuestionContentRenderer} đổi thành thẻ &lt;img&gt;.
 */
@Service
public class QuestionPdfExtractor {

    public static final Pattern IMAGE_MARKER = Pattern.compile("\\[img:([a-f0-9]{32}\\.png)\\]");

    /** Bỏ qua ảnh quá nhỏ (đường kẻ, dấu chấm trang trí) - tính theo đơn vị điểm trên trang. */
    private static final float MIN_DISPLAY_SIZE = 12f;
    private static final int MAX_IMAGES_PER_FILE = 300;

    private final QuestionImageStore imageStore;

    public QuestionPdfExtractor(QuestionImageStore imageStore) {
        this.imageStore = imageStore;
    }

    /**
     * @param withImages true: trích và lưu hình ảnh, chèn thẻ [img:...]; false: chỉ lấy chữ (dùng cho tệp đáp án).
     */
    public String extract(byte[] pdfBytes, boolean withImages) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            List<List<Item>> pages = new ArrayList<>();
            for (int i = 0; i < doc.getNumberOfPages(); i++) pages.add(new ArrayList<>());

            LineCollector text = new LineCollector(pages);
            text.setSortByPosition(true);
            text.writeText(doc, Writer.nullWriter());

            if (withImages) {
                int[] budget = {MAX_IMAGES_PER_FILE};
                for (int i = 0; i < doc.getNumberOfPages(); i++) {
                    PDPage page = doc.getPage(i);
                    new ImageLocator(page, pages.get(i), budget).processPage(page);
                }
            }

            StringBuilder sb = new StringBuilder();
            for (List<Item> items : pages) {
                items.sort(Comparator.comparingDouble(it -> it.y));
                for (Item it : items) sb.append(it.text).append('\n');
            }
            return sb.toString();
        }
    }

    /** Một dòng chữ hoặc một hình, kèm vị trí dọc tính từ mép trên trang. */
    private record Item(double y, String text) {
    }

    /** Gom chữ thành từng dòng kèm tọa độ dọc (đường chân chữ). */
    private static class LineCollector extends PDFTextStripper {
        private final List<List<Item>> pages;
        private final StringBuilder line = new StringBuilder();
        private double lineY = -1;

        LineCollector(List<List<Item>> pages) {
            this.pages = pages;
        }

        @Override
        protected void writeString(String text, List<TextPosition> positions) {
            if (lineY < 0 && positions != null && !positions.isEmpty()) {
                lineY = positions.get(0).getYDirAdj();
            }
            line.append(text);
        }

        @Override
        protected void writeWordSeparator() {
            line.append(' ');
        }

        @Override
        protected void writeLineSeparator() {
            flush();
        }

        @Override
        protected void endPage(PDPage page) throws IOException {
            flush();
            super.endPage(page);
        }

        private void flush() {
            String t = line.toString().trim();
            if (!t.isEmpty()) {
                int idx = getCurrentPageNo() - 1;
                if (idx >= 0 && idx < pages.size()) pages.get(idx).add(new Item(Math.max(lineY, 0), t));
            }
            line.setLength(0);
            lineY = -1;
        }
    }

    /** Tìm các hình trong trang (kể cả hình nằm trong form XObject) và vị trí của chúng. */
    private class ImageLocator extends PDFStreamEngine {
        private final List<Item> items;
        private final float pageTop;
        private final int[] budget;

        ImageLocator(PDPage page, List<Item> items, int[] budget) {
            this.items = items;
            this.budget = budget;
            PDRectangle box = page.getCropBox();
            this.pageTop = box.getUpperRightY();
            addOperator(new Concatenate(this));
            addOperator(new SetGraphicsStateParameters(this));
            addOperator(new Save(this));
            addOperator(new Restore(this));
            addOperator(new SetMatrix(this));
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if (!"Do".equals(operator.getName()) || operands.isEmpty() || !(operands.get(0) instanceof COSName name)) {
                super.processOperator(operator, operands);
                return;
            }
            PDXObject xobject = getResources().getXObject(name);
            if (xobject instanceof PDFormXObject form) {
                showForm(form);
            } else if (xobject instanceof PDImageXObject image) {
                handleImage(image);
            }
        }

        private void handleImage(PDImageXObject image) {
            if (budget[0] <= 0) return;
            Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
            Point2D.Float p0 = ctm.transformPoint(0, 0);
            Point2D.Float p1 = ctm.transformPoint(1, 1);
            float width = Math.abs(p1.x - p0.x);
            float height = Math.abs(p1.y - p0.y);
            if (width < MIN_DISPLAY_SIZE || height < MIN_DISPLAY_SIZE) return;

            try {
                BufferedImage bi = image.getImage();
                if (bi == null) return;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (!ImageIO.write(bi, "png", out)) return;
                String fileName = imageStore.savePng(out.toByteArray());
                budget[0]--;

                double top = pageTop - Math.max(p0.y, p1.y);
                // Lấy mép trên ảnh cộng thêm một chút để ảnh nằm cạnh dòng tiêu đề câu hỏi
                // được xếp sau dòng đó (chứ không bị gán nhầm vào câu phía trên).
                double sortY = top + Math.min(12.0, height / 2.0);
                items.add(new Item(sortY, "[img:" + fileName + "]"));
            } catch (Exception ignored) {
                // Ảnh hỏng hoặc định dạng màu không đọc được: bỏ qua ảnh, vẫn giữ phần chữ.
            }
        }
    }
}
