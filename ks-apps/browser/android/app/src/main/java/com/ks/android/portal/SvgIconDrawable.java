package com.ks.android.portal;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal dependency-free SVG renderer for custom tab group icons.
 * Supports common icon markup: svg, g, path, rect, circle, ellipse, line,
 * polyline and polygon with fills, strokes, opacity, transforms and viewBox.
 */
final class SvgIconDrawable extends Drawable {
    private static final int MAX_SVG_LENGTH = GroupStyle.MAX_SVG_LENGTH;

    private final List<Shape> shapes;
    private final RectF viewBox;
    private ColorFilter colorFilter;

    private SvgIconDrawable(List<Shape> shapes, RectF viewBox) {
        this.shapes = shapes;
        this.viewBox = viewBox;
    }

    static SvgIconDrawable create(String source, int currentColor) {
        if (source == null) {
            return null;
        }
        String svg = source.trim();
        if (svg.isEmpty() || svg.length() > MAX_SVG_LENGTH) {
            return null;
        }
        String lower = svg.toLowerCase(Locale.US);
        if (lower.contains("<!doctype") || lower.contains("<!entity")) {
            return null;
        }
        boolean hasSvgRoot = lower.contains("<svg");
        String document = svg;
        if (!hasSvgRoot) {
            document = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">"
                    + svg + "</svg>";
        }
        try {
            Parser parser = new Parser(currentColor);
            parser.parse(document);
            if (parser.shapes.isEmpty()) {
                return null;
            }
            return new SvgIconDrawable(parser.shapes, parser.viewBox);
        } catch (Exception exception) {
            return null;
        }
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty() || viewBox.width() <= 0f || viewBox.height() <= 0f) {
            return;
        }
        float scale = Math.min(bounds.width() / viewBox.width(),
                bounds.height() / viewBox.height());
        if (scale <= 0f) {
            return;
        }
        float dx = bounds.left + (bounds.width() - viewBox.width() * scale) / 2f
                - viewBox.left * scale;
        float dy = bounds.top + (bounds.height() - viewBox.height() * scale) / 2f
                - viewBox.top * scale;
        int save = canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);
        for (int i = 0; i < shapes.size(); i++) {
            shapes.get(i).draw(canvas);
        }
        canvas.restoreToCount(save);
    }

    @Override
    public void setAlpha(int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        for (int i = 0; i < shapes.size(); i++) {
            shapes.get(i).setAlpha(clamped);
        }
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        this.colorFilter = colorFilter;
        for (int i = 0; i < shapes.size(); i++) {
            shapes.get(i).setColorFilter(colorFilter);
        }
        invalidateSelf();
    }

    ColorFilter getColorFilter() {
        return colorFilter;
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private static final class Shape {
        final Path path;
        final Paint fillPaint;
        final Paint strokePaint;
        final int fillAlpha;
        final int strokeAlpha;

        Shape(Path path, Paint fillPaint, int fillAlpha, Paint strokePaint, int strokeAlpha) {
            this.path = path;
            this.fillPaint = fillPaint;
            this.fillAlpha = fillAlpha;
            this.strokePaint = strokePaint;
            this.strokeAlpha = strokeAlpha;
        }

        void draw(Canvas canvas) {
            if (fillPaint != null) {
                canvas.drawPath(path, fillPaint);
            }
            if (strokePaint != null) {
                canvas.drawPath(path, strokePaint);
            }
        }

        void setAlpha(int alpha) {
            if (fillPaint != null) {
                fillPaint.setAlpha(Math.round(fillAlpha * alpha / 255f));
            }
            if (strokePaint != null) {
                strokePaint.setAlpha(Math.round(strokeAlpha * alpha / 255f));
            }
        }

        void setColorFilter(ColorFilter filter) {
            if (fillPaint != null) {
                fillPaint.setColorFilter(filter);
            }
            if (strokePaint != null) {
                strokePaint.setColorFilter(filter);
            }
        }
    }

    private static final class State {
        Integer fillColor;
        Integer strokeColor;
        float strokeWidth = 1f;
        float fillOpacity = 1f;
        float strokeOpacity = 1f;
        float opacity = 1f;
        int currentColor;
        boolean evenOdd;
        Paint.Cap cap = Paint.Cap.BUTT;
        Paint.Join join = Paint.Join.MITER;
        float miter = 4f;
        boolean visible = true;

        State copy() {
            State copy = new State();
            copy.fillColor = fillColor;
            copy.strokeColor = strokeColor;
            copy.strokeWidth = strokeWidth;
            copy.fillOpacity = fillOpacity;
            copy.strokeOpacity = strokeOpacity;
            copy.opacity = opacity;
            copy.currentColor = currentColor;
            copy.evenOdd = evenOdd;
            copy.cap = cap;
            copy.join = join;
            copy.miter = miter;
            copy.visible = visible;
            return copy;
        }
    }

    private static final class Parser {
        final List<Shape> shapes = new ArrayList<Shape>();
        final RectF viewBox = new RectF(0f, 0f, 24f, 24f);
        final int initialColor;
        final List<State> states = new ArrayList<State>();
        final List<Matrix2D> matrices = new ArrayList<Matrix2D>();
        boolean viewBoxSet;
        boolean sawSvg;

        Parser(int initialColor) {
            this.initialColor = initialColor;
        }

        void parse(String document) throws Exception {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(new StringReader(document));
            int depth = 0;
            int ignoreDepth = -1;
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = safeLower(parser.getName());
                    if (ignoreDepth >= 0) {
                        event = parser.next();
                        continue;
                    }
                    if (isIgnoredTag(tag)) {
                        ignoreDepth = depth;
                        event = parser.next();
                        continue;
                    }
                    Map<String, String> props = readProperties(parser);
                    State parentState = states.isEmpty() ? null : states.get(states.size() - 1);
                    Matrix2D parentMatrix = matrices.isEmpty()
                            ? Matrix2D.identity() : matrices.get(matrices.size() - 1);
                    State state = parentState == null ? defaultState() : parentState.copy();
                    Matrix2D matrix = parentMatrix.copy();
                    if ("svg".equals(tag) && !sawSvg) {
                        sawSvg = true;
                        parseViewBox(props);
                    }
                    applyProperties(state, props);
                    String transform = get(props, "transform");
                    if (transform != null && !transform.trim().isEmpty()) {
                        Matrix2D local = parseTransform(transform);
                        matrix = matrix.multiply(local);
                    }
                    if (isShapeTag(tag)) {
                        Path path = buildShapePath(tag, props);
                        if (path != null) {
                            Shape shape = buildShape(path, state, matrix);
                            if (shape != null) {
                                shapes.add(shape);
                            }
                        }
                    }
                    states.add(state);
                    matrices.add(matrix);
                } else if (event == XmlPullParser.END_TAG) {
                    if (ignoreDepth == depth) {
                        ignoreDepth = -1;
                    } else if (ignoreDepth < 0) {
                        if (!states.isEmpty()) {
                            states.remove(states.size() - 1);
                        }
                        if (!matrices.isEmpty()) {
                            matrices.remove(matrices.size() - 1);
                        }
                    }
                    depth--;
                }
                event = parser.next();
            }
            if (!sawSvg) {
                throw new IllegalArgumentException("Missing svg root");
            }
        }

        private State defaultState() {
            State state = new State();
            state.currentColor = initialColor;
            state.fillColor = Integer.valueOf(initialColor);
            return state;
        }

        private void parseViewBox(Map<String, String> props) {
            String viewBoxValue = get(props, "viewbox");
            if (viewBoxValue != null) {
                float[] numbers = parseNumbers(viewBoxValue);
                if (numbers != null && numbers.length >= 4
                        && numbers[2] > 0f && numbers[3] > 0f) {
                    viewBox.set(numbers[0], numbers[1],
                            numbers[0] + numbers[2], numbers[1] + numbers[3]);
                    viewBoxSet = true;
                    return;
                }
            }
            float width = parseLength(get(props, "width"), 0f);
            float height = parseLength(get(props, "height"), 0f);
            if (width > 0f && height > 0f) {
                viewBox.set(0f, 0f, width, height);
                viewBoxSet = true;
            }
        }

        private void applyProperties(State state, Map<String, String> props) {
            String colorValue = get(props, "color");
            if (colorValue != null && !"inherit".equalsIgnoreCase(colorValue.trim())) {
                Integer parsedColor = parseColor(colorValue, state.currentColor);
                if (parsedColor != null) {
                    state.currentColor = parsedColor.intValue();
                }
            }
            String opacity = get(props, "opacity");
            if (opacity != null) {
                float value = parseOpacity(opacity, 1f);
                state.opacity *= value;
            }
            String fill = get(props, "fill");
            if (fill != null && !"inherit".equalsIgnoreCase(fill.trim())) {
                state.fillColor = parseColor(fill, state.currentColor);
            }
            String fillOpacity = get(props, "fill-opacity");
            if (fillOpacity != null) {
                state.fillOpacity = parseOpacity(fillOpacity, state.fillOpacity);
            }
            String fillRule = get(props, "fill-rule");
            if (fillRule != null) {
                state.evenOdd = "evenodd".equalsIgnoreCase(fillRule.trim());
            }
            String stroke = get(props, "stroke");
            if (stroke != null && !"inherit".equalsIgnoreCase(stroke.trim())) {
                state.strokeColor = parseColor(stroke, state.currentColor);
            }
            String strokeWidth = get(props, "stroke-width");
            if (strokeWidth != null) {
                state.strokeWidth = Math.max(0f, parseLength(strokeWidth, state.strokeWidth));
            }
            String strokeOpacity = get(props, "stroke-opacity");
            if (strokeOpacity != null) {
                state.strokeOpacity = parseOpacity(strokeOpacity, state.strokeOpacity);
            }
            String lineCap = get(props, "stroke-linecap");
            if (lineCap != null) {
                String cap = lineCap.trim().toLowerCase(Locale.US);
                if ("round".equals(cap)) {
                    state.cap = Paint.Cap.ROUND;
                } else if ("square".equals(cap)) {
                    state.cap = Paint.Cap.SQUARE;
                } else {
                    state.cap = Paint.Cap.BUTT;
                }
            }
            String lineJoin = get(props, "stroke-linejoin");
            if (lineJoin != null) {
                String join = lineJoin.trim().toLowerCase(Locale.US);
                if ("round".equals(join)) {
                    state.join = Paint.Join.ROUND;
                } else if ("bevel".equals(join)) {
                    state.join = Paint.Join.BEVEL;
                } else {
                    state.join = Paint.Join.MITER;
                }
            }
            String miter = get(props, "stroke-miterlimit");
            if (miter != null) {
                state.miter = Math.max(1f, parseLength(miter, state.miter));
            }
            String display = get(props, "display");
            if (display != null && "none".equalsIgnoreCase(display.trim())) {
                state.visible = false;
            }
            String visibility = get(props, "visibility");
            if (visibility != null) {
                String value = visibility.trim().toLowerCase(Locale.US);
                if ("hidden".equals(value) || "collapse".equals(value)) {
                    state.visible = false;
                }
            }
        }

        private Shape buildShape(Path path, State state, Matrix2D matrix) {
            if (path == null || path.isEmpty() || !state.visible) {
                return null;
            }
            boolean hasFill = state.fillColor != null;
            boolean hasStroke = state.strokeColor != null && state.strokeWidth > 0f;
            if (!hasFill && !hasStroke) {
                return null;
            }
            if (!matrix.isIdentity()) {
                Matrix androidMatrix = new Matrix();
                androidMatrix.setValues(new float[]{
                        matrix.a, matrix.c, matrix.e,
                        matrix.b, matrix.d, matrix.f,
                        0f, 0f, 1f
                });
                path.transform(androidMatrix);
            }
            path.setFillType(state.evenOdd
                    ? Path.FillType.EVEN_ODD : Path.FillType.WINDING);
            float matrixScale = matrix.scaleFactor();

            Paint fillPaint = null;
            int fillBaseAlpha = 0;
            if (hasFill) {
                int color = state.fillColor.intValue();
                fillBaseAlpha = clampAlpha(Color.alpha(color) * state.opacity
                        * state.fillOpacity);
                if (fillBaseAlpha > 0) {
                    fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    fillPaint.setStyle(Paint.Style.FILL);
                    fillPaint.setColor(color);
                    fillPaint.setAlpha(fillBaseAlpha);
                }
            }
            Paint strokePaint = null;
            int strokeBaseAlpha = 0;
            if (hasStroke) {
                int color = state.strokeColor.intValue();
                strokeBaseAlpha = clampAlpha(Color.alpha(color) * state.opacity
                        * state.strokeOpacity);
                if (strokeBaseAlpha > 0) {
                    strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    strokePaint.setStyle(Paint.Style.STROKE);
                    strokePaint.setColor(color);
                    strokePaint.setAlpha(strokeBaseAlpha);
                    strokePaint.setStrokeWidth(state.strokeWidth * matrixScale);
                    strokePaint.setStrokeCap(state.cap);
                    strokePaint.setStrokeJoin(state.join);
                    strokePaint.setStrokeMiter(state.miter);
                }
            }
            if (fillPaint == null && strokePaint == null) {
                return null;
            }
            return new Shape(path, fillPaint, fillBaseAlpha,
                    strokePaint, strokeBaseAlpha);
        }
    }

    private static boolean isIgnoredTag(String tag) {
        return "defs".equals(tag) || "clippath".equals(tag) || "mask".equals(tag)
                || "pattern".equals(tag) || "symbol".equals(tag) || "marker".equals(tag)
                || "lineargradient".equals(tag) || "radialgradient".equals(tag)
                || "style".equals(tag) || "title".equals(tag) || "desc".equals(tag)
                || "metadata".equals(tag) || "filter".equals(tag) || "script".equals(tag);
    }

    private static boolean isShapeTag(String tag) {
        return "path".equals(tag) || "rect".equals(tag) || "circle".equals(tag)
                || "ellipse".equals(tag) || "line".equals(tag)
                || "polyline".equals(tag) || "polygon".equals(tag);
    }

    private static Map<String, String> readProperties(XmlPullParser parser) {
        Map<String, String> props = new HashMap<String, String>();
        int count = parser.getAttributeCount();
        for (int i = 0; i < count; i++) {
            String name = parser.getAttributeName(i);
            if (name == null) {
                continue;
            }
            String lower = name.toLowerCase(Locale.US);
            if ("xmlns".equals(lower) || lower.startsWith("xmlns:") || lower.startsWith("xml:")) {
                continue;
            }
            String value = parser.getAttributeValue(i);
            props.put(lower, value);
        }
        String style = props.get("style");
        if (style != null) {
            String[] declarations = style.split(";");
            for (int i = 0; i < declarations.length; i++) {
                String declaration = declarations[i];
                int colon = declaration.indexOf(':');
                if (colon <= 0) {
                    continue;
                }
                String key = declaration.substring(0, colon).trim().toLowerCase(Locale.US);
                String value = declaration.substring(colon + 1).trim();
                if (!key.isEmpty() && !value.isEmpty()) {
                    props.put(key, value);
                }
            }
        }
        return props;
    }

    private static String get(Map<String, String> props, String key) {
        return props.get(key);
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.US);
    }

    private static Path buildShapePath(String tag, Map<String, String> props) {
        if ("path".equals(tag)) {
            String data = get(props, "d");
            if (data == null || data.trim().isEmpty()) {
                return null;
            }
            return parsePathData(data);
        }
        if ("rect".equals(tag)) {
            float x = parseLength(get(props, "x"), 0f);
            float y = parseLength(get(props, "y"), 0f);
            float width = parseLength(get(props, "width"), 0f);
            float height = parseLength(get(props, "height"), 0f);
            if (width <= 0f || height <= 0f) {
                return null;
            }
            String rxValue = get(props, "rx");
            String ryValue = get(props, "ry");
            float rx = rxValue == null ? -1f : parseLength(rxValue, -1f);
            float ry = ryValue == null ? -1f : parseLength(ryValue, -1f);
            if (rx < 0f && ry < 0f) {
                rx = 0f;
                ry = 0f;
            } else if (rx < 0f) {
                rx = ry;
            } else if (ry < 0f) {
                ry = rx;
            }
            rx = Math.max(0f, Math.min(rx, width / 2f));
            ry = Math.max(0f, Math.min(ry, height / 2f));
            Path path = new Path();
            if (rx <= 0f || ry <= 0f) {
                path.addRect(x, y, x + width, y + height, Path.Direction.CW);
            } else {
                path.addRoundRect(new RectF(x, y, x + width, y + height),
                        rx, ry, Path.Direction.CW);
            }
            return path;
        }
        if ("circle".equals(tag)) {
            float cx = parseLength(get(props, "cx"), 0f);
            float cy = parseLength(get(props, "cy"), 0f);
            float r = parseLength(get(props, "r"), 0f);
            if (r <= 0f) {
                return null;
            }
            Path path = new Path();
            path.addOval(new RectF(cx - r, cy - r, cx + r, cy + r), Path.Direction.CW);
            return path;
        }
        if ("ellipse".equals(tag)) {
            float cx = parseLength(get(props, "cx"), 0f);
            float cy = parseLength(get(props, "cy"), 0f);
            float rx = parseLength(get(props, "rx"), 0f);
            float ry = parseLength(get(props, "ry"), 0f);
            if (rx <= 0f || ry <= 0f) {
                return null;
            }
            Path path = new Path();
            path.addOval(new RectF(cx - rx, cy - ry, cx + rx, cy + ry),
                    Path.Direction.CW);
            return path;
        }
        if ("line".equals(tag)) {
            float x1 = parseLength(get(props, "x1"), 0f);
            float y1 = parseLength(get(props, "y1"), 0f);
            float x2 = parseLength(get(props, "x2"), 0f);
            float y2 = parseLength(get(props, "y2"), 0f);
            Path path = new Path();
            path.moveTo(x1, y1);
            path.lineTo(x2, y2);
            return path;
        }
        if ("polyline".equals(tag) || "polygon".equals(tag)) {
            String points = get(props, "points");
            if (points == null || points.trim().isEmpty()) {
                return null;
            }
            float[] numbers = parseNumbers(points);
            if (numbers == null || numbers.length < 4) {
                return null;
            }
            Path path = new Path();
            path.moveTo(numbers[0], numbers[1]);
            for (int i = 2; i + 1 < numbers.length; i += 2) {
                path.lineTo(numbers[i], numbers[i + 1]);
            }
            if ("polygon".equals(tag)) {
                path.close();
            }
            return path;
        }
        return null;
    }

    private static Matrix2D parseTransform(String transform) {
        Matrix2D result = Matrix2D.identity();
        int length = transform.length();
        int index = 0;
        while (index < length) {
            while (index < length && (Character.isWhitespace(transform.charAt(index))
                    || transform.charAt(index) == ',')) {
                index++;
            }
            int nameStart = index;
            while (index < length && Character.isLetter(transform.charAt(index))) {
                index++;
            }
            if (index == nameStart) {
                break;
            }
            String name = transform.substring(nameStart, index).toLowerCase(Locale.US);
            while (index < length && Character.isWhitespace(transform.charAt(index))) {
                index++;
            }
            if (index >= length || transform.charAt(index) != '(') {
                break;
            }
            int end = transform.indexOf(')', index);
            if (end < 0) {
                break;
            }
            String args = transform.substring(index + 1, end);
            index = end + 1;
            float[] values = parseNumbers(args);
            if (values == null || values.length == 0) {
                continue;
            }
            Matrix2D operation = Matrix2D.identity();
            if ("matrix".equals(name) && values.length >= 6) {
                operation.a = values[0];
                operation.b = values[1];
                operation.c = values[2];
                operation.d = values[3];
                operation.e = values[4];
                operation.f = values[5];
            } else if ("translate".equals(name)) {
                operation.e = values[0];
                operation.f = values.length > 1 ? values[1] : 0f;
            } else if ("scale".equals(name)) {
                operation.a = values[0];
                operation.d = values.length > 1 ? values[1] : values[0];
            } else if ("rotate".equals(name)) {
                double radians = Math.toRadians(values[0]);
                float cos = (float) Math.cos(radians);
                float sin = (float) Math.sin(radians);
                Matrix2D rotation = Matrix2D.identity();
                rotation.a = cos;
                rotation.b = sin;
                rotation.c = -sin;
                rotation.d = cos;
                if (values.length >= 3) {
                    Matrix2D toCenter = Matrix2D.identity();
                    toCenter.e = values[1];
                    toCenter.f = values[2];
                    Matrix2D fromCenter = Matrix2D.identity();
                    fromCenter.e = -values[1];
                    fromCenter.f = -values[2];
                    operation = toCenter.multiply(rotation).multiply(fromCenter);
                } else {
                    operation = rotation;
                }
            } else if ("skewx".equals(name)) {
                operation.c = (float) Math.tan(Math.toRadians(values[0]));
            } else if ("skewy".equals(name)) {
                operation.b = (float) Math.tan(Math.toRadians(values[0]));
            } else {
                continue;
            }
            result = result.multiply(operation);
        }
        return result;
    }

    private static final class Matrix2D {
        float a = 1f;
        float b = 0f;
        float c = 0f;
        float d = 1f;
        float e = 0f;
        float f = 0f;

        static Matrix2D identity() {
            return new Matrix2D();
        }

        Matrix2D copy() {
            Matrix2D copy = new Matrix2D();
            copy.a = a;
            copy.b = b;
            copy.c = c;
            copy.d = d;
            copy.e = e;
            copy.f = f;
            return copy;
        }

        Matrix2D multiply(Matrix2D other) {
            Matrix2D result = new Matrix2D();
            result.a = a * other.a + c * other.b;
            result.b = b * other.a + d * other.b;
            result.c = a * other.c + c * other.d;
            result.d = b * other.c + d * other.d;
            result.e = a * other.e + c * other.f + e;
            result.f = b * other.e + d * other.f + f;
            return result;
        }

        boolean isIdentity() {
            return a == 1f && b == 0f && c == 0f && d == 1f && e == 0f && f == 0f;
        }

        float scaleFactor() {
            float determinant = Math.abs(a * d - b * c);
            return determinant <= 0f ? 1f : (float) Math.sqrt(determinant);
        }
    }

    private static Path parsePathData(String data) {
        PathParser parser = new PathParser(data);
        return parser.parse();
    }

    private static final class PathParser {
        private final String data;
        private final int length;
        private int index;
        private final Path path = new Path();
        private float currentX;
        private float currentY;
        private float startX;
        private float startY;
        private float lastControlX;
        private float lastControlY;
        private char lastCommand;

        PathParser(String data) {
            this.data = data;
            this.length = data.length();
        }

        Path parse() {
            char command = 0;
            while (true) {
                skipSeparators();
                if (index >= length) {
                    break;
                }
                char next = data.charAt(index);
                if (isCommandLetter(next)) {
                    command = next;
                    index++;
                } else if (command == 0) {
                    break;
                } else if (command == 'Z' || command == 'z') {
                    break;
                }
                if (command == 0) {
                    break;
                }
                boolean relative = Character.isLowerCase(command);
                char upper = Character.toUpperCase(command);
                if (upper == 'M') {
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x += currentX;
                        y += currentY;
                    }
                    path.moveTo(x, y);
                    currentX = x;
                    currentY = y;
                    startX = x;
                    startY = y;
                    lastControlX = x;
                    lastControlY = y;
                    lastCommand = 'M';
                    command = relative ? 'l' : 'L';
                } else if (upper == 'L') {
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x += currentX;
                        y += currentY;
                    }
                    path.lineTo(x, y);
                    currentX = x;
                    currentY = y;
                    lastControlX = x;
                    lastControlY = y;
                    lastCommand = 'L';
                } else if (upper == 'H') {
                    float x = nextNumber();
                    if (relative) {
                        x += currentX;
                    }
                    path.lineTo(x, currentY);
                    currentX = x;
                    lastControlX = x;
                    lastControlY = currentY;
                    lastCommand = 'H';
                } else if (upper == 'V') {
                    float y = nextNumber();
                    if (relative) {
                        y += currentY;
                    }
                    path.lineTo(currentX, y);
                    currentY = y;
                    lastControlX = currentX;
                    lastControlY = y;
                    lastCommand = 'V';
                } else if (upper == 'C') {
                    float x1 = nextNumber();
                    float y1 = nextNumber();
                    float x2 = nextNumber();
                    float y2 = nextNumber();
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x1 += currentX;
                        y1 += currentY;
                        x2 += currentX;
                        y2 += currentY;
                        x += currentX;
                        y += currentY;
                    }
                    path.cubicTo(x1, y1, x2, y2, x, y);
                    lastControlX = x2;
                    lastControlY = y2;
                    currentX = x;
                    currentY = y;
                    lastCommand = 'C';
                } else if (upper == 'S') {
                    float x2 = nextNumber();
                    float y2 = nextNumber();
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x2 += currentX;
                        y2 += currentY;
                        x += currentX;
                        y += currentY;
                    }
                    float x1;
                    float y1;
                    if (lastCommand == 'C' || lastCommand == 'S') {
                        x1 = 2f * currentX - lastControlX;
                        y1 = 2f * currentY - lastControlY;
                    } else {
                        x1 = currentX;
                        y1 = currentY;
                    }
                    path.cubicTo(x1, y1, x2, y2, x, y);
                    lastControlX = x2;
                    lastControlY = y2;
                    currentX = x;
                    currentY = y;
                    lastCommand = 'S';
                } else if (upper == 'Q') {
                    float x1 = nextNumber();
                    float y1 = nextNumber();
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x1 += currentX;
                        y1 += currentY;
                        x += currentX;
                        y += currentY;
                    }
                    path.quadTo(x1, y1, x, y);
                    lastControlX = x1;
                    lastControlY = y1;
                    currentX = x;
                    currentY = y;
                    lastCommand = 'Q';
                } else if (upper == 'T') {
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x += currentX;
                        y += currentY;
                    }
                    float x1;
                    float y1;
                    if (lastCommand == 'Q' || lastCommand == 'T') {
                        x1 = 2f * currentX - lastControlX;
                        y1 = 2f * currentY - lastControlY;
                    } else {
                        x1 = currentX;
                        y1 = currentY;
                    }
                    path.quadTo(x1, y1, x, y);
                    lastControlX = x1;
                    lastControlY = y1;
                    currentX = x;
                    currentY = y;
                    lastCommand = 'T';
                } else if (upper == 'A') {
                    float rx = nextNumber();
                    float ry = nextNumber();
                    float rotation = nextNumber();
                    boolean largeArc = nextFlag();
                    boolean sweep = nextFlag();
                    float x = nextNumber();
                    float y = nextNumber();
                    if (relative) {
                        x += currentX;
                        y += currentY;
                    }
                    arcTo(rx, ry, rotation, largeArc, sweep, x, y);
                    lastControlX = currentX;
                    lastControlY = currentY;
                    lastCommand = 'A';
                } else if (upper == 'Z') {
                    path.close();
                    currentX = startX;
                    currentY = startY;
                    lastControlX = currentX;
                    lastControlY = currentY;
                    lastCommand = 'Z';
                    command = 0;
                } else {
                    throw new IllegalArgumentException("Unsupported path command");
                }
            }
            return path.isEmpty() ? null : path;
        }

        private void arcTo(float rx, float ry, float rotationDegrees,
                           boolean largeArc, boolean sweep, float endX, float endY) {
            float startXValue = currentX;
            float startYValue = currentY;
            if (startXValue == endX && startYValue == endY) {
                return;
            }
            rx = Math.abs(rx);
            ry = Math.abs(ry);
            if (rx == 0f || ry == 0f) {
                path.lineTo(endX, endY);
                currentX = endX;
                currentY = endY;
                return;
            }
            double phi = Math.toRadians(rotationDegrees % 360f);
            double cosPhi = Math.cos(phi);
            double sinPhi = Math.sin(phi);
            double dx = (startXValue - endX) / 2.0;
            double dy = (startYValue - endY) / 2.0;
            double x1p = cosPhi * dx + sinPhi * dy;
            double y1p = -sinPhi * dx + cosPhi * dy;
            double rx2 = rx * rx;
            double ry2 = ry * ry;
            double x1p2 = x1p * x1p;
            double y1p2 = y1p * y1p;
            double lambda = x1p2 / rx2 + y1p2 / ry2;
            if (lambda > 1.0) {
                double scale = Math.sqrt(lambda);
                rx = (float) (rx * scale);
                ry = (float) (ry * scale);
                rx2 = rx * rx;
                ry2 = ry * ry;
            }
            double numerator = rx2 * ry2 - rx2 * y1p2 - ry2 * x1p2;
            double denominator = rx2 * y1p2 + ry2 * x1p2;
            if (denominator == 0.0) {
                path.lineTo(endX, endY);
                currentX = endX;
                currentY = endY;
                return;
            }
            double sign = (largeArc == sweep) ? -1.0 : 1.0;
            double factor = sign * Math.sqrt(Math.max(0.0, numerator / denominator));
            double cxp = factor * (rx * y1p / ry);
            double cyp = factor * (-ry * x1p / rx);
            double centerX = cosPhi * cxp - sinPhi * cyp + (startXValue + endX) / 2.0;
            double centerY = sinPhi * cxp + cosPhi * cyp + (startYValue + endY) / 2.0;
            double ux = (x1p - cxp) / rx;
            double uy = (y1p - cyp) / ry;
            double vx = (-x1p - cxp) / rx;
            double vy = (-y1p - cyp) / ry;
            double startAngle = Math.atan2(uy, ux);
            double deltaAngle = angleBetween(ux, uy, vx, vy);
            if (!sweep && deltaAngle > 0.0) {
                deltaAngle -= 2.0 * Math.PI;
            } else if (sweep && deltaAngle < 0.0) {
                deltaAngle += 2.0 * Math.PI;
            }
            int segments = Math.max(1, (int) Math.ceil(Math.abs(deltaAngle) / (Math.PI / 2.0)));
            double delta = deltaAngle / segments;
            double t = 4.0 / 3.0 * Math.tan(delta / 4.0);
            for (int i = 0; i < segments; i++) {
                double angle1 = startAngle + i * delta;
                double angle2 = angle1 + delta;
                double cos1 = Math.cos(angle1);
                double sin1 = Math.sin(angle1);
                double cos2 = Math.cos(angle2);
                double sin2 = Math.sin(angle2);
                double control1u = cos1 - t * sin1;
                double control1v = sin1 + t * cos1;
                double control2u = cos2 + t * sin2;
                double control2v = sin2 - t * cos2;
                float c1x = ellipseX(centerX, cosPhi, sinPhi, rx, ry, control1u, control1v);
                float c1y = ellipseY(centerY, cosPhi, sinPhi, rx, ry, control1u, control1v);
                float c2x = ellipseX(centerX, cosPhi, sinPhi, rx, ry, control2u, control2v);
                float c2y = ellipseY(centerY, cosPhi, sinPhi, rx, ry, control2u, control2v);
                float ex = ellipseX(centerX, cosPhi, sinPhi, rx, ry, cos2, sin2);
                float ey = ellipseY(centerY, cosPhi, sinPhi, rx, ry, cos2, sin2);
                path.cubicTo(c1x, c1y, c2x, c2y, ex, ey);
            }
            currentX = endX;
            currentY = endY;
        }

        private static float ellipseX(double centerX, double cosPhi, double sinPhi,
                                      double rx, double ry, double u, double v) {
            return (float) (centerX + rx * cosPhi * u - ry * sinPhi * v);
        }

        private static float ellipseY(double centerY, double cosPhi, double sinPhi,
                                      double rx, double ry, double u, double v) {
            return (float) (centerY + rx * sinPhi * u + ry * cosPhi * v);
        }

        private static double angleBetween(double ux, double uy, double vx, double vy) {
            double dot = ux * vx + uy * vy;
            double length = Math.sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy));
            if (length == 0.0) {
                return 0.0;
            }
            double cosine = Math.max(-1.0, Math.min(1.0, dot / length));
            double angle = Math.acos(cosine);
            if (ux * vy - uy * vx < 0.0) {
                angle = -angle;
            }
            return angle;
        }

        private float nextNumber() {
            skipSeparators();
            if (index >= length) {
                throw new IllegalArgumentException("Expected number");
            }
            int start = index;
            char c = data.charAt(index);
            if (c == '+' || c == '-') {
                index++;
            }
            boolean hasDigits = false;
            while (index < length && Character.isDigit(data.charAt(index))) {
                index++;
                hasDigits = true;
            }
            if (index < length && data.charAt(index) == '.') {
                index++;
                while (index < length && Character.isDigit(data.charAt(index))) {
                    index++;
                    hasDigits = true;
                }
            }
            if (!hasDigits) {
                throw new IllegalArgumentException("Invalid number");
            }
            if (index < length && (data.charAt(index) == 'e' || data.charAt(index) == 'E')) {
                int exponentStart = index;
                index++;
                if (index < length && (data.charAt(index) == '+' || data.charAt(index) == '-')) {
                    index++;
                }
                boolean exponentDigits = false;
                while (index < length && Character.isDigit(data.charAt(index))) {
                    index++;
                    exponentDigits = true;
                }
                if (!exponentDigits) {
                    index = exponentStart;
                }
            }
            return Float.parseFloat(data.substring(start, index));
        }

        private boolean nextFlag() {
            skipSeparators();
            if (index >= length) {
                throw new IllegalArgumentException("Expected flag");
            }
            char c = data.charAt(index);
            if (c == '0' || c == '1') {
                index++;
                return c == '1';
            }
            return nextNumber() != 0f;
        }

        private void skipSeparators() {
            while (index < length) {
                char c = data.charAt(index);
                if (Character.isWhitespace(c) || c == ',') {
                    index++;
                } else {
                    break;
                }
            }
        }

        private static boolean isCommandLetter(char c) {
            return c == 'M' || c == 'm' || c == 'L' || c == 'l'
                    || c == 'H' || c == 'h' || c == 'V' || c == 'v'
                    || c == 'C' || c == 'c' || c == 'S' || c == 's'
                    || c == 'Q' || c == 'q' || c == 'T' || c == 't'
                    || c == 'A' || c == 'a' || c == 'Z' || c == 'z';
        }
    }

    private static float parseLength(String raw, float fallback) {
        if (raw == null) {
            return fallback;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return fallback;
        }
        int end = 0;
        int length = value.length();
        if (end < length && (value.charAt(end) == '+' || value.charAt(end) == '-')) {
            end++;
        }
        boolean digits = false;
        while (end < length && Character.isDigit(value.charAt(end))) {
            end++;
            digits = true;
        }
        if (end < length && value.charAt(end) == '.') {
            end++;
            while (end < length && Character.isDigit(value.charAt(end))) {
                end++;
                digits = true;
            }
        }
        if (!digits) {
            return fallback;
        }
        if (end < length && (value.charAt(end) == 'e' || value.charAt(end) == 'E')) {
            int save = end;
            end++;
            if (end < length && (value.charAt(end) == '+' || value.charAt(end) == '-')) {
                end++;
            }
            boolean exponentDigits = false;
            while (end < length && Character.isDigit(value.charAt(end))) {
                end++;
                exponentDigits = true;
            }
            if (!exponentDigits) {
                end = save;
            }
        }
        try {
            return Float.parseFloat(value.substring(0, end));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static float[] parseNumbers(String raw) {
        if (raw == null) {
            return null;
        }
        List<Float> values = new ArrayList<Float>();
        int length = raw.length();
        int index = 0;
        while (index < length) {
            while (index < length) {
                char c = raw.charAt(index);
                if (Character.isWhitespace(c) || c == ',' || c == '(' || c == ')') {
                    index++;
                } else {
                    break;
                }
            }
            if (index >= length) {
                break;
            }
            int start = index;
            char c = raw.charAt(index);
            if (c == '+' || c == '-') {
                index++;
            }
            boolean digits = false;
            while (index < length && Character.isDigit(raw.charAt(index))) {
                index++;
                digits = true;
            }
            if (index < length && raw.charAt(index) == '.') {
                index++;
                while (index < length && Character.isDigit(raw.charAt(index))) {
                    index++;
                    digits = true;
                }
            }
            if (!digits) {
                index++;
                continue;
            }
            if (index < length && (raw.charAt(index) == 'e' || raw.charAt(index) == 'E')) {
                int save = index;
                index++;
                if (index < length && (raw.charAt(index) == '+' || raw.charAt(index) == '-')) {
                    index++;
                }
                boolean exponentDigits = false;
                while (index < length && Character.isDigit(raw.charAt(index))) {
                    index++;
                    exponentDigits = true;
                }
                if (!exponentDigits) {
                    index = save;
                }
            }
            try {
                values.add(Float.valueOf(Float.parseFloat(raw.substring(start, index))));
            } catch (NumberFormatException ignored) {
            }
        }
        if (values.isEmpty()) {
            return null;
        }
        float[] result = new float[values.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = values.get(i).floatValue();
        }
        return result;
    }

    private static float parseOpacity(String raw, float fallback) {
        String value = raw == null ? "" : raw.trim();
        try {
            if (value.endsWith("%")) {
                float percent = Float.parseFloat(value.substring(0, value.length() - 1));
                return Math.max(0f, Math.min(1f, percent / 100f));
            }
            return Math.max(0f, Math.min(1f, Float.parseFloat(value)));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static int clampAlpha(float value) {
        return Math.max(0, Math.min(255, Math.round(value)));
    }

    private static Integer parseColor(String raw, int currentColor) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.US);
        if (value.isEmpty()) {
            return null;
        }
        if ("none".equals(value) || "transparent".equals(value)) {
            return null;
        }
        if ("currentcolor".equals(value)) {
            return Integer.valueOf(currentColor);
        }
        if (value.startsWith("url(")) {
            return Integer.valueOf(currentColor);
        }
        if (value.startsWith("rgb")) {
            int open = value.indexOf('(');
            int close = value.lastIndexOf(')');
            if (open >= 0 && close > open) {
                String inside = value.substring(open + 1, close)
                        .replace('/', ',').replace(' ', ',');
                String[] parts = inside.split(",");
                List<Float> numbers = new ArrayList<Float>();
                for (int i = 0; i < parts.length; i++) {
                    String part = parts[i].trim();
                    if (part.isEmpty()) {
                        continue;
                    }
                    try {
                        if (part.endsWith("%")) {
                            numbers.add(Float.valueOf(
                                    Float.parseFloat(part.substring(0, part.length() - 1))
                                            * 2.55f));
                        } else {
                            numbers.add(Float.valueOf(Float.parseFloat(part)));
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (numbers.size() >= 3) {
                    int red = clampColor(numbers.get(0).floatValue());
                    int green = clampColor(numbers.get(1).floatValue());
                    int blue = clampColor(numbers.get(2).floatValue());
                    int alpha = 255;
                    if (numbers.size() >= 4) {
                        float a = numbers.get(3).floatValue();
                        alpha = clampColor(a <= 1f ? a * 255f : a);
                    }
                    return Integer.valueOf(Color.argb(alpha, red, green, blue));
                }
            }
            return null;
        }
        if (value.startsWith("#")) {
            return parseHexColor(value.substring(1));
        }
        return parseNamedColor(value);
    }

    private static int clampColor(float value) {
        return Math.max(0, Math.min(255, Math.round(value)));
    }

    private static Integer parseHexColor(String hex) {
        if (hex == null) {
            return null;
        }
        String value = hex.trim();
        int length = value.length();
        if (length != 3 && length != 4 && length != 6 && length != 8) {
            return null;
        }
        for (int i = 0; i < length; i++) {
            if (Character.digit(value.charAt(i), 16) < 0) {
                return null;
            }
        }
        if (length == 3 || length == 4) {
            StringBuilder expanded = new StringBuilder(length * 2);
            for (int i = 0; i < length; i++) {
                char c = value.charAt(i);
                expanded.append(c).append(c);
            }
            value = expanded.toString();
            length = value.length();
        }
        try {
            long parsed = Long.parseLong(value, 16);
            if (length == 6) {
                return Integer.valueOf(0xFF000000 | (int) parsed);
            }
            int red = (int) ((parsed >> 24) & 0xFF);
            int green = (int) ((parsed >> 16) & 0xFF);
            int blue = (int) ((parsed >> 8) & 0xFF);
            int alpha = (int) (parsed & 0xFF);
            return Integer.valueOf(Color.argb(alpha, red, green, blue));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Integer parseNamedColor(String name) {
        if ("black".equals(name)) {
            return Integer.valueOf(Color.BLACK);
        }
        if ("white".equals(name)) {
            return Integer.valueOf(Color.WHITE);
        }
        if ("red".equals(name)) {
            return Integer.valueOf(Color.RED);
        }
        if ("green".equals(name)) {
            return Integer.valueOf(0xFF008000);
        }
        if ("lime".equals(name)) {
            return Integer.valueOf(0xFF00FF00);
        }
        if ("blue".equals(name)) {
            return Integer.valueOf(Color.BLUE);
        }
        if ("yellow".equals(name)) {
            return Integer.valueOf(Color.YELLOW);
        }
        if ("orange".equals(name)) {
            return Integer.valueOf(0xFFFFA500);
        }
        if ("purple".equals(name)) {
            return Integer.valueOf(0xFF800080);
        }
        if ("pink".equals(name)) {
            return Integer.valueOf(0xFFFFC0CB);
        }
        if ("gray".equals(name) || "grey".equals(name)) {
            return Integer.valueOf(0xFF808080);
        }
        if ("silver".equals(name)) {
            return Integer.valueOf(0xFFC0C0C0);
        }
        if ("cyan".equals(name) || "aqua".equals(name)) {
            return Integer.valueOf(Color.CYAN);
        }
        if ("magenta".equals(name) || "fuchsia".equals(name)) {
            return Integer.valueOf(Color.MAGENTA);
        }
        if ("maroon".equals(name)) {
            return Integer.valueOf(0xFF800000);
        }
        if ("olive".equals(name)) {
            return Integer.valueOf(0xFF808000);
        }
        if ("navy".equals(name)) {
            return Integer.valueOf(0xFF000080);
        }
        if ("teal".equals(name)) {
            return Integer.valueOf(0xFF008080);
        }
        if ("gold".equals(name)) {
            return Integer.valueOf(0xFFFFD700);
        }
        if ("indigo".equals(name)) {
            return Integer.valueOf(0xFF4B0082);
        }
        if ("violet".equals(name)) {
            return Integer.valueOf(0xFFEE82EE);
        }
        if ("brown".equals(name)) {
            return Integer.valueOf(0xFFA52A2A);
        }
        return null;
    }
}
