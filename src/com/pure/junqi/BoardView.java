package com.pure.junqi;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Random;

/**
 * 军棋棋盘视图：木质 12×5 棋盘（公路细线 / 铁路双粗线 / 行营 / 大本营 / 前线），
 * 立体棋子牌（楷体兵种字），暗子背面，翻子动画、移动滑动动画、战斗残影、选中高亮、
 * 可走点、最后一手、提示呼吸残影、双人旋转 180°。
 * 背景与棋盘面预渲染为位图；专用贴图画笔 bp 避免 alpha 污染导致色彩闪变。
 */
public class BoardView extends View {

    public interface Listener {
        void onNodeTap(int node);
    }

    public Board board = new Board();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float left, top, cell, boardW, boardH, pad;
    private boolean interactive = true;
    private Listener listener;
    private boolean flipped = false;
    private int moveSpeed = 1;

    private int lastFrom = -1, lastTo = -1;
    private int selNode = -1;
    private ArrayList<Integer> selTargets = new ArrayList<>();

    // 配色（暖木）
    private static final int BG_WOOD_A = 0xFF5A3A1C;
    private static final int BG_WOOD_B = 0xFF3C2610;
    private static final int FACE_A = 0xFFEBCD97;
    private static final int FACE_B = 0xFFD9B274;
    private static final int COLOR_LINE = 0xFF7A5327;
    private static final int COLOR_RAIL = 0xFF5A3A1A;
    private static final int RED_INK = 0xFFB43327;
    private static final int BLUE_INK = 0xFF2B4C86;

    // 动画
    private boolean animating = false;
    private int animType = 0;  // 1 = 翻子, 2 = 移动
    private int animNode = -1, animFrom = -1, animTo = -1;
    private int animKind = 0, animOwner = 0, animResult = 0;
    private ArrayList<int[]> animRemoved = new ArrayList<>(); // {node, kind, owner}
    private long animStart = 0, animDur = 300;
    private Runnable animOnDone = null;

    private long animDurationMs() { return moveSpeed == 0 ? 520 : (moveSpeed == 2 ? 170 : 300); }

    // 提示残影
    private int hintA = -1, hintB = -1, hintColor = 0;
    private boolean hintActive = false;
    private long hintStart = 0;
    private static final long HINT_DUR = 4500;

    private Bitmap bgBitmap, boardBitmap;
    private Bitmap darkBmp;
    private final Bitmap[][] pieceCache = new Bitmap[13][3]; // [kind][owner] owner:1红 2蓝
    private float builtCell = -1;
    private String lastError = null;

    private static Typeface kaiTypeface;
    private Typeface font() {
        if (kaiTypeface == null) {
            try {
                kaiTypeface = Typeface.createFromAsset(getContext().getAssets(), "kai.ttf");
            } catch (Throwable t) {
                kaiTypeface = Typeface.create("serif", Typeface.BOLD);
            }
        }
        return kaiTypeface != null ? kaiTypeface : Typeface.DEFAULT;
    }

    public BoardView(Context c) { super(c); }

    public void setListener(Listener l) { this.listener = l; }
    public void setInteractive(boolean b) { interactive = b; invalidate(); }
    public void setFlipped(boolean f) { flipped = f; invalidate(); }
    public void setMoveSpeed(int s) { moveSpeed = s; }

    public void setBoard(Board b) {
        this.board = b;
        lastFrom = lastTo = -1;
        selNode = -1;
        selTargets.clear();
        animating = false;
        animOnDone = null;
        hintActive = false;
        if (getWidth() > 0 && getHeight() > 0) {
            layoutBoard();
            buildTextures();
        }
        invalidate();
    }

    public void setSelection(int node, ArrayList<Integer> targets) {
        selNode = node;
        selTargets.clear();
        if (targets != null) selTargets.addAll(targets);
        invalidate();
    }

    public void clearSelection() { setSelection(-1, null); }

    public void setLastMove(int from, int to) {
        lastFrom = from; lastTo = to;
        invalidate();
    }

    /**
     * 提示：翻子建议在 node 显示呼吸圈；走子建议显示「起点圈 + 连线 + 空心落点框」。
     * 注意：目标点只画空心标记，绝不画实体棋子位图，否则会被误认为该点已有棋子。
     */
    public void showHint(int a, int b, int color) {
        hintA = a; hintB = b; hintColor = color;
        hintStart = System.currentTimeMillis();
        hintActive = true;
        invalidate();
    }

    public void clearHint() {
        if (hintActive) { hintActive = false; invalidate(); }
    }

    public void animateFlip(int node, Runnable onDone) {
        animType = 1; animNode = node;
        animRemoved.clear();
        animStart = System.currentTimeMillis();
        animDur = animDurationMs();
        animOnDone = onDone;
        animating = true;
        interactive = false;
        hintActive = false;
        invalidate();
    }

    /**
     * 移动动画。removed：被移除的棋子 {node, kind, owner}，动画期间保留半透明残影 + 红圈。
     * result 决定动画末尾棋子是否淡出。
     */
    public void animateMove(int from, int to, int kind, int owner, int result,
                            ArrayList<int[]> removed, Runnable onDone) {
        animType = 2; animFrom = from; animTo = to;
        animKind = kind; animOwner = owner; animResult = result;
        animRemoved.clear();
        if (removed != null) animRemoved.addAll(removed);
        animStart = System.currentTimeMillis();
        animDur = animDurationMs();
        animOnDone = onDone;
        animating = true;
        interactive = false;
        hintActive = false;
        invalidate();
    }

    // ---------------- 坐标 ----------------

    private float sx(int node) {
        int c = board.colOf(node);
        int dc = flipped ? (Board.COLS - 1 - c) : c;
        return left + dc * cell;
    }

    private float sy(int node) {
        int r = board.rowOf(node);
        int dr = flipped ? (Board.ROWS - 1 - r) : r;
        return top + dr * cell;
    }

    private int nearest(float px, float py) {
        int dc = Math.round((px - left) / cell);
        int dr = Math.round((py - top) / cell);
        if (dc < 0 || dc >= Board.COLS || dr < 0 || dr >= Board.ROWS) return -1;
        int c = flipped ? (Board.COLS - 1 - dc) : dc;
        int r = flipped ? (Board.ROWS - 1 - dr) : dr;
        int node = board.idx(c, r);
        if (Math.hypot(px - sx(node), py - sy(node)) > cell * 0.58f) return -1;
        return node;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layoutBoard();
        buildTextures();
    }

    private void layoutBoard() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float margin = Math.min(w, h) * 0.028f;
        float availW = w - margin * 2;
        float availH = h - margin * 2;
        float padRatio = 0.60f;
        cell = Math.min(availW / (Board.COLS - 1 + 2 * padRatio),
                        availH / (Board.ROWS - 1 + 2 * padRatio));
        pad = cell * padRatio;
        boardW = cell * (Board.COLS - 1);
        boardH = cell * (Board.ROWS - 1);
        left = (w - boardW) / 2f;
        top = (h - boardH) / 2f;
    }

    private RectF boardFace() {
        // 军棋为竖长棋盘（5 列 12 行），手机上高度是瓶颈、两侧留白较多。
        // 让木质面板横向铺满宽度，网格线居中，观感更像一块实体木棋盘。
        float mx = Math.max(1f, getWidth() * 0.025f);
        return new RectF(mx, top - pad, getWidth() - mx, top + boardH + pad);
    }

    // ---------------- 纹理 ----------------

    private void buildTextures() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || cell <= 0) return;
        bgBitmap = makeBgWood(w, h);
        boardBitmap = makeBoardFace();
        buildPieceCache();
        builtCell = cell;
    }

    private Bitmap makeBgWood(int w, int h) {
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(bm);
        Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG);
        wp.setShader(new LinearGradient(0, 0, w, 0, BG_WOOD_A, BG_WOOD_B, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, wp);
        wp.setShader(null);
        Random rnd = new Random(20261105L);
        float plank = Math.max(24f, cell * 2.2f);
        for (float x = 0; x < w; x += plank) {
            wp.setColor(Color.argb(6 + rnd.nextInt(15), 20, 10, 2));
            c.drawRect(x, 0, Math.min(x + plank, w), h, wp);
            wp.setColor(Color.argb(80, 26, 13, 4));
            c.drawRect(x, 0, x + Math.max(1.2f, cell * 0.02f), h, wp);
        }
        wp.setStyle(Paint.Style.STROKE);
        wp.setStrokeWidth(1.2f);
        int lines = Math.max(40, (int) (w / 7));
        for (int i = 0; i < lines; i++) {
            float x = rnd.nextInt(Math.max(1, w));
            wp.setColor(Color.argb(9 + rnd.nextInt(15), 46, 26, 8));
            Path ph = new Path();
            ph.moveTo(x, -10);
            float xx = x, step = Math.max(60f, h / 4f);
            for (float y = 0; y < h + step; y += step) {
                xx += (rnd.nextFloat() - 0.5f) * cell * 0.13f;
                ph.quadTo(xx + (rnd.nextFloat() - 0.5f) * 10, y + step / 2f, xx, y + step);
            }
            c.drawPath(ph, wp);
        }
        return bm;
    }

    private Bitmap makeBoardFace() {
        int w = getWidth(), h = getHeight();
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        RectF face = boardFace();

        Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG);
        wp.setShader(new LinearGradient(face.left, face.top, face.right, face.bottom,
                FACE_A, FACE_B, Shader.TileMode.CLAMP));
        wp.setShadowLayer(cell * 0.10f, 0, cell * 0.06f, 0x66000000);
        c.drawRoundRect(face, cell * 0.16f, cell * 0.16f, wp);
        wp.clearShadowLayer();
        wp.setShader(null);

        // 面内木纹
        c.save();
        Path clip = new Path();
        clip.addRoundRect(face, cell * 0.16f, cell * 0.16f, Path.Direction.CW);
        c.clipPath(clip);
        Random rnd = new Random(9137L);
        Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
        gp.setStyle(Paint.Style.STROKE);
        gp.setStrokeWidth(1.2f);
        int nLines = Math.max(30, (int) (face.height() / (cell * 0.16f)));
        for (int i = 0; i < nLines; i++) {
            float y = face.top + rnd.nextFloat() * face.height();
            gp.setColor(Color.argb(7 + rnd.nextInt(12), 128, 88, 44));
            Path ph = new Path();
            ph.moveTo(face.left - 6, y);
            float yy = y, step = Math.max(70f, face.width() / 3f);
            for (float x = face.left; x < face.right + step; x += step) {
                yy += (rnd.nextFloat() - 0.5f) * 7;
                ph.quadTo(x + step / 2f, yy + (rnd.nextFloat() - 0.5f) * 9, x + step, yy);
            }
            c.drawPath(ph, gp);
        }
        c.restore();

        drawRoadLines(c);
        drawRailLines(c);
        drawFrontLine(c);
        drawNodes(c);
        return bm;
    }

    /** 公路细线（含行营斜线） */
    private void drawRoadLines(Canvas c) {
        p.setShader(null);
        p.clearShadowLayer();
        p.setAlpha(255);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.argb(190, COLOR_LINE >>> 16 & 0xFF, COLOR_LINE >>> 8 & 0xFF, COLOR_LINE & 0xFF));
        p.setStrokeWidth(Math.max(1.2f, cell * 0.022f));
        for (int i = 0; i < Board.N; i++) {
            for (int j : board.road[i]) {
                if (j <= i) continue;
                c.drawLine(sx(i), sy(i), sx(j), sy(j), p);
            }
        }
    }

    /** 铁路：双粗线 */
    private void drawRailLines(Canvas c) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(COLOR_RAIL);
        float sw = Math.max(1.5f, cell * 0.026f);
        float off = Math.max(1.2f, cell * 0.048f);
        p.setStrokeWidth(sw);
        // 竖线 col0 / col4，横跨全 12 行
        for (int col : new int[]{0, 4}) {
            int a = board.idx(col, 0), b = board.idx(col, Board.ROWS - 1);
            float x1 = sx(a), x2 = sx(b), y1 = Math.min(sy(a), sy(b)), y2 = Math.max(sy(a), sy(b));
            c.drawLine(x1 - off, y1, x2 - off, y2, p);
            c.drawLine(x1 + off, y1, x2 + off, y2, p);
        }
        // 横线 row1/5/6/10，纵贯 5 列
        for (int row : new int[]{1, 5, 6, 10}) {
            int a = board.idx(0, row), b = board.idx(Board.COLS - 1, row);
            float y = sy(a), x1 = Math.min(sx(a), sx(b)), x2 = Math.max(sx(a), sx(b));
            c.drawLine(x1, y - off, x2, y - off, p);
            c.drawLine(x1, y + off, x2, y + off, p);
        }
    }

    /** 前线分界带 + 上下对称的"前线"字样 */
    private void drawFrontLine(Canvas c) {
        float yMid = top + 5.5f * cell;
        RectF face = boardFace();
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(26, 90, 58, 26));
        c.drawRect(face.left, yMid - cell * 0.42f, face.right, yMid + cell * 0.42f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.argb(120, 122, 83, 39));
        p.setStrokeWidth(Math.max(1f, cell * 0.016f));
        c.drawLine(face.left, yMid - cell * 0.42f, face.right, yMid - cell * 0.42f, p);
        c.drawLine(face.left, yMid + cell * 0.42f, face.right, yMid + cell * 0.42f, p);

        textP.setTypeface(font());
        textP.setStyle(Paint.Style.FILL_AND_STROKE);
        textP.setStrokeWidth(Math.max(0.6f, cell * 0.008f));
        textP.setColor(Color.argb(150, 96, 64, 30));
        textP.setTextSize(cell * 0.46f);
        textP.setTextAlign(Paint.Align.CENTER);
        drawCenterText(c, "前线", left + boardW * 0.24f, yMid, false);
        drawCenterText(c, "前线", left + boardW * 0.76f, yMid, true);
    }

    private void drawCenterText(Canvas c, String s, float cx, float cy, boolean rotate) {
        c.save();
        if (rotate) c.rotate(180, cx, cy);
        android.graphics.Rect b = new android.graphics.Rect();
        textP.getTextBounds(s, 0, s.length(), b);
        c.drawText(s, cx, cy - (b.top + b.bottom) / 2f, textP);
        c.restore();
    }

    /** 节点：兵站小圆点、行营圆+斜线、大本营方框 */
    private void drawNodes(Canvas c) {
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < Board.N; i++) {
            float x = sx(i), y = sy(i);
            if (board.nodeType[i] == Board.CAMP) {
                // 行营：圆 + 对角斜线
                float r = cell * 0.30f;
                p.setColor(COLOR_LINE);
                p.setStrokeWidth(Math.max(1.5f, cell * 0.032f));
                c.drawCircle(x, y, r, p);
                p.setStrokeWidth(Math.max(1f, cell * 0.020f));
                float d = r * 0.62f;
                c.drawLine(x - d, y - d, x + d, y + d, p);
                c.drawLine(x + d, y - d, x - d, y + d, p);
            } else if (board.nodeType[i] == Board.HQ) {
                // 大本营：双框 + 中心"本"字
                float r = cell * 0.34f;
                p.setColor(COLOR_LINE);
                p.setStrokeWidth(Math.max(1.4f, cell * 0.026f));
                c.drawRect(x - r, y - r, x + r, y + r, p);
                p.setStrokeWidth(Math.max(1f, cell * 0.016f));
                c.drawRect(x - r * 0.78f, y - r * 0.78f, x + r * 0.78f, y + r * 0.78f, p);
                textP.setTypeface(font());
                textP.setStyle(Paint.Style.FILL);
                textP.setColor(Color.argb(95, 122, 83, 39));
                textP.setTextSize(cell * 0.30f);
                textP.setTextAlign(Paint.Align.CENTER);
                android.graphics.Rect b = new android.graphics.Rect();
                textP.getTextBounds("本", 0, 1, b);
                c.drawText("本", x, y - (b.top + b.bottom) / 2f, textP);
            } else {
                // 兵站：小圆点
                p.setStyle(Paint.Style.FILL);
                p.setColor(COLOR_LINE);
                c.drawCircle(x, y, Math.max(1.6f, cell * 0.045f), p);
                p.setStyle(Paint.Style.STROKE);
            }
        }
    }

    // ---------------- 棋子位图 ----------------

    private void buildPieceCache() {
        if (cell <= 0) return;
        float w = cell * 0.82f, h = cell * 0.84f;
        darkBmp = makePieceBitmap(w, h, 0, 0, false);
        for (int k = 1; k <= 12; k++) {
            pieceCache[k][Board.RED] = makePieceBitmap(w, h, k, Board.RED, true);
            pieceCache[k][Board.BLUE] = makePieceBitmap(w, h, k, Board.BLUE, true);
        }
    }

    private Bitmap makePieceBitmap(float w, float h, int kind, int owner, boolean up) {
        float shadow = cell * 0.09f;
        int W = (int) (w + shadow * 2 + 4), H = (int) (h + shadow * 2 + 4);
        Bitmap bm = Bitmap.createBitmap(Math.max(8, W), Math.max(8, H), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        float cx = W / 2f, cy = H / 2f;
        float l = cx - w / 2f, t = cy - h / 2f, r = cx + w / 2f, b = cy + h / 2f;
        RectF rect = new RectF(l, t, r, b);
        float rad = cell * 0.13f;

        Paint pp = new Paint(Paint.ANTI_ALIAS_FLAG);
        // 投影
        pp.setShadowLayer(shadow * 0.9f, 0, shadow * 0.55f, 0x70000000);
        int ink = (owner == Board.RED) ? RED_INK : BLUE_INK;
        if (!up) {
            pp.setColor(0xFF6B3A22);
            c.drawRoundRect(rect, rad, rad, pp);
        } else {
            pp.setColor(0xFFF3E4C4);
            c.drawRoundRect(rect, rad, rad, pp);
        }
        pp.clearShadowLayer();

        // 立体渐变
        int topC, botC;
        if (!up) { topC = 0xFF8A4E2E; botC = 0xFF4E2814; }
        else { topC = 0xFFFBF0D6; botC = 0xFFE0C79A; }
        pp.setShader(new LinearGradient(l, t, l, b, topC, botC, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, rad, rad, pp);
        pp.setShader(null);

        // 高光
        pp.setShader(new RadialGradient(l + w * 0.28f, t + h * 0.22f, w * 0.5f,
                0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, rad, rad, pp);
        pp.setShader(null);

        // 边框
        pp.setStyle(Paint.Style.STROKE);
        pp.setStrokeWidth(Math.max(1.3f, cell * 0.032f));
        if (!up) pp.setColor(0xFFC79A56);
        else pp.setColor(ink);
        c.drawRoundRect(rect, rad, rad, pp);
        pp.setStrokeWidth(Math.max(0.8f, cell * 0.014f));
        pp.setColor(up ? Color.argb(120, 255, 255, 255) : Color.argb(90, 220, 170, 100));
        c.drawRoundRect(new RectF(l + cell * 0.05f, t + cell * 0.05f, r - cell * 0.05f, b - cell * 0.05f),
                rad * 0.8f, rad * 0.8f, pp);
        pp.setStyle(Paint.Style.FILL);

        // 文字
        String txt;
        if (!up) txt = "军";
        else txt = Board.KIND_NAME[kind];
        textP.setTypeface(font());
        textP.setStyle(Paint.Style.FILL_AND_STROKE);
        textP.setStrokeWidth(Math.max(0.5f, cell * 0.012f)); // 假粗体，雕刻感
        float ts = cell * (txt.length() >= 2 ? 0.33f : 0.46f);
        textP.setTextSize(ts);
        textP.setTextAlign(Paint.Align.CENTER);
        // 自适应：两字过宽则缩小
        android.graphics.Rect tb = new android.graphics.Rect();
        textP.getTextBounds(txt, 0, txt.length(), tb);
        if (tb.width() > w * 0.86f) {
            ts *= (w * 0.86f) / tb.width();
            textP.setTextSize(ts);
            textP.getTextBounds(txt, 0, txt.length(), tb);
        }
        if (!up) textP.setColor(0xFFE8C888);
        else textP.setColor(ink);
        float ty = cy - (tb.top + tb.bottom) / 2f;
        c.drawText(txt, cx, ty, textP);

        // 军旗角标
        if (up && kind == Board.FLAG) {
            pp.setStyle(Paint.Style.FILL);
            pp.setColor(ink);
            c.drawRect(r - cell * 0.14f, t + cell * 0.03f, r - cell * 0.03f, t + cell * 0.10f, pp);
        }
        // 地雷角点
        if (up && kind == Board.MINE) {
            pp.setStyle(Paint.Style.FILL);
            pp.setColor(ink);
            c.drawCircle(l + cell * 0.11f, b - cell * 0.11f, cell * 0.035f, pp);
            c.drawCircle(r - cell * 0.11f, b - cell * 0.11f, cell * 0.035f, pp);
        }
        return bm;
    }

    private Bitmap bitmapOf(int kind, int owner, boolean up) {
        if (!up || kind <= 0 || kind > 12) return darkBmp;
        Bitmap b = pieceCache[kind][owner == Board.RED ? Board.RED : Board.BLUE];
        return b != null ? b : darkBmp;
    }

    private void drawPiece(Canvas g, float cx, float cy, Bitmap bm, float scale, float alpha) {
        if (bm == null) return;
        float w = bm.getWidth() * scale, h = bm.getHeight() * scale;
        bp.setAlpha((int) (255 * Math.max(0, Math.min(1, alpha))));
        g.drawBitmap(bm, null, new RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f), bp);
        bp.setAlpha(255);
    }

    private void drawPieceAt(Canvas g, int node, int kind, int owner, boolean up,
                             float scale, float alpha) {
        drawPiece(g, sx(node), sy(node), bitmapOf(kind, owner, up), scale, alpha);
    }

    // ---------------- 绘制 ----------------

    @Override
    protected void onDraw(Canvas g) {
        super.onDraw(g);
        try {
            if (cell <= 0) layoutBoard();
            if (bgBitmap == null || boardBitmap == null || darkBmp == null || builtCell != cell) buildTextures();
            if (bgBitmap != null) g.drawBitmap(bgBitmap, 0, 0, bp);
            if (boardBitmap != null) g.drawBitmap(boardBitmap, 0, 0, bp);
            drawSelectionUnder(g);
            drawPieces(g);
            drawSelectionOver(g);
            drawLastMarker(g);
            if (hintActive) drawHint(g);
            if (animating) driveAnim(g);
            lastError = null;
        } catch (Throwable t) {
            lastError = (t != null ? t.getClass().getSimpleName() + ": " + t.getMessage() : "err");
        }
        if (lastError != null) drawError(g);
    }

    private void drawPieces(Canvas g) {
        p.setShader(null); p.clearShadowLayer(); p.setAlpha(255);
        for (int i = 0; i < Board.N; i++) {
            if (board.kind[i] == 0) continue;
            if (animating) {
                if (animType == 1 && i == animNode) continue;      // 翻子单独画
                if (animType == 2 && i == animTo &&
                        (animResult == Board.RES_WIN || animResult == Board.RES_FLAG)) continue;
            }
            boolean up = board.faceUp[i];
            drawPieceAt(g, i, board.kind[i], board.owner[i], up, 1f, 1f);
        }
    }

    private void drawSelectionUnder(Canvas g) {
        if (selNode < 0 || selTargets.isEmpty()) return;
        for (int t : selTargets) {
            float x = sx(t), y = sy(t);
            if (board.kind[t] == 0) {
                // 空点：金色实心小圆
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.argb(215, 60, 150, 70));
                g.drawCircle(x, y, cell * 0.14f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.4f, cell * 0.028f));
                p.setColor(Color.argb(170, 255, 255, 255));
                g.drawCircle(x, y, cell * 0.14f, p);
            }
        }
    }

    private void drawSelectionOver(Canvas g) {
        if (selNode < 0) return;
        // 选中框
        float sx0 = sx(selNode), sy0 = sy(selNode);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(2.4f, cell * 0.055f));
        ring.setColor(0xFFFFD86A);
        g.drawRoundRect(new RectF(sx0 - cell * 0.42f, sy0 - cell * 0.43f,
                        sx0 + cell * 0.42f, sy0 + cell * 0.43f), cell * 0.13f, cell * 0.13f, ring);
        // 可攻击目标按预测胜负分色：
        //   红圈 + 叉        = 能打赢（或扛旗）
        //   橙圈 + 感叹号 + 文字 = 必败 / 同归于尽，点下去还会二次确认，防止误送子
        for (int t : selTargets) {
            if (board.kind[t] == 0) continue;
            float x = sx(t), y = sy(t);
            int out = board.predictOutcome(selNode, t);
            boolean risky = (out == Board.OUT_LOSE || out == Board.OUT_BOTH);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(Math.max(2f, cell * 0.05f));
            ring.setColor(risky ? Color.argb(238, 0xF2, 0x96, 0x1E)
                                : Color.argb(230, 0xDC, 0x3C, 0x28));
            float r = cell * 0.40f;
            g.drawCircle(x, y, r, ring);
            float d = cell * 0.16f;
            if (risky) {
                g.drawLine(x, y - d, x, y + d * 0.22f, ring);
                ring.setStyle(Paint.Style.FILL);
                g.drawCircle(x, y + d * 0.70f, Math.max(1.6f, cell * 0.032f), ring);
                ring.setStyle(Paint.Style.STROKE);
            } else {
                g.drawLine(x - d, y - d, x + d, y + d, ring);
                g.drawLine(x + d, y - d, x - d, y + d, ring);
            }
            if (risky) {
                String tag = (out == Board.OUT_BOTH) ? "同归" : "必败";
                textP.setTypeface(font());
                textP.setTextAlign(Paint.Align.CENTER);
                textP.setTextSize(cell * 0.20f);
                textP.setStyle(Paint.Style.FILL_AND_STROKE);
                textP.setStrokeWidth(Math.max(0.8f, cell * 0.030f));
                textP.setColor(0xFF3A2008);
                g.drawText(tag, x, y + cell * 0.56f, textP);   // 深色描边
                textP.setStyle(Paint.Style.FILL);
                textP.setColor(0xFFFFD070);
                g.drawText(tag, x, y + cell * 0.56f, textP);   // 亮色字面
            }
        }
    }

    private void drawLastMarker(Canvas g) {
        if (lastTo < 0) return;
        if (animating && lastTo == animTo) return;
        float x = sx(lastTo), y = sy(lastTo);
        if (board.kind[lastTo] == 0) return;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1.8f, cell * 0.035f));
        ring.setColor(Color.argb(210, 255, 224, 130));
        g.drawCircle(x, y, cell * 0.47f, ring);
    }

    // ---------------- 动画 ----------------

    private void driveAnim(Canvas g) {
        float prog = Math.min(1f, (System.currentTimeMillis() - animStart) / (float) animDur);
        float e = prog * prog * (3f - 2f * prog); // smoothstep

        if (animType == 1) {
            // 翻子：前半段画暗子（横向压扁），后半段画明子（横向展开）
            int k = board.kind[animNode], o = board.owner[animNode];
            boolean showUp = prog >= 0.5f;
            float sc = Math.max(0.06f, Math.abs(1f - 2f * prog));
            Bitmap bm = showUp ? bitmapOf(k, o, true) : darkBmp;
            g.save();
            // 用横向缩放模拟翻转
            float cx = sx(animNode), cy = sy(animNode);
            float w = (bm != null ? bm.getWidth() : 0) / 2f;
            float h = (bm != null ? bm.getHeight() : 0) / 2f;
            bp.setAlpha(255);
            if (bm != null) {
                g.drawBitmap(bm, null, new RectF(cx - w * sc, cy - h, cx + w * sc, cy + h), bp);
            }
            g.restore();
        } else {
            // 被移除的棋子：半透明残影 + 扩散红圈
            for (int[] rm : animRemoved) {
                int node = rm[0], k = rm[1], o = rm[2];
                float x = sx(node), y = sy(node);
                float a = 1f - prog;
                drawPiece(g, x, y, bitmapOf(k, o, true), 1f + 0.06f * prog, a * 0.9f);
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(cell * 0.07f);
                ring.setColor(Color.argb((int) (220 * a), 0xE5, 0x30, 0x20));
                g.drawCircle(x, y, cell * (0.18f + 0.42f * prog), ring);
            }
            // 移动中的棋子
            float x0 = sx(animFrom), y0 = sy(animFrom), x1 = sx(animTo), y1 = sy(animTo);
            float cx = x0 + (x1 - x0) * e, cy = y0 + (y1 - y0) * e;
            float alpha = 1f;
            if (animResult == Board.RES_LOSE || animResult == Board.RES_BOTH) {
                alpha = prog < 0.62f ? 1f : (1f - (prog - 0.62f) / 0.38f);
            }
            Bitmap moving = bitmapOf(animKind, animOwner, true);
            drawPiece(g, cx, cy, moving, 1.06f, alpha);
        }

        if (prog >= 1f) {
            animating = false;
            Runnable r = animOnDone; animOnDone = null;
            invalidate();
            if (r != null) r.run();
        } else {
            postInvalidateDelayed(16);
        }
    }

    private void drawHint(Canvas g) {
        long dt = System.currentTimeMillis() - hintStart;
        if (dt >= HINT_DUR) { hintActive = false; invalidate(); return; }
        float phase = (float) ((System.currentTimeMillis() % 1000) / 1000.0);
        float pulse = 0.5f - 0.5f * (float) Math.cos(phase * Math.PI * 2);

        // 提示只画「呼吸圈 + 连线 + 空心落点框」，绝不画实体棋子位图。
        // 旧实现会在目标点画一张与起点同兵种的半透明棋子（例如两个营长），
        // 玩家误以为该点已有己方棋子，点过去后看到「两个营长合并成一个」。
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(cell * 0.065f);
        ring.setColor(Color.argb((int) (210 * pulse), 0xFF, 0xD8, 0x60));
        if (hintA >= 0) {
            g.drawCircle(sx(hintA), sy(hintA), cell * (0.48f + 0.12f * pulse), ring);
        }
        if (hintB >= 0 && hintB != hintA) {
            float hx = sx(hintB), hy = sy(hintB);
            g.drawCircle(hx, hy, cell * (0.48f + 0.12f * pulse), ring);

            // 起点 → 落点 连线（指示方向）
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(cell * 0.045f);
            p.setColor(Color.argb((int) (150 * pulse), 0xFF, 0xD8, 0x60));
            g.drawLine(sx(hintA), sy(hintA), hx, hy, p);

            // 空心落点框：只有轮廓 + 准星，不含兵种文字与棋子底色，
            // 一眼可辨是「建议走到这里」，而不是「这里已经有一枚棋子」。
            ring.setStrokeWidth(Math.max(2f, cell * 0.05f));
            ring.setColor(Color.argb((int) (60 + 170 * pulse), 0xFF, 0xD8, 0x60));
            float rw = cell * 0.30f, rh = cell * 0.32f;
            g.drawRoundRect(new RectF(hx - rw, hy - rh, hx + rw, hy + rh),
                    cell * 0.10f, cell * 0.10f, ring);
            float cross = cell * 0.11f;
            g.drawLine(hx - cross, hy, hx + cross, hy, ring);
            g.drawLine(hx, hy - cross, hx, hy + cross, ring);

            // 文字标签：明确这是「建议落点」的标记，不是棋子
            textP.setTypeface(font());
            textP.setStyle(Paint.Style.FILL);
            textP.setColor(Color.argb((int) (110 + 145 * pulse), 0xFF, 0xE6, 0x9A));
            textP.setTextSize(cell * 0.22f);
            textP.setTextAlign(Paint.Align.CENTER);
            g.drawText("落点", hx, hy - rh - cell * 0.10f, textP);
        }
        postInvalidateDelayed(33);
    }

    private void drawError(Canvas g) {
        Paint e = new Paint(Paint.ANTI_ALIAS_FLAG);
        e.setColor(0xFFB00020);
        e.setStyle(Paint.Style.FILL);
        g.drawRect(0, 0, getWidth(), getHeight(), e);
        e.setColor(0xFFFFFFFF);
        e.setTextSize(Math.max(11f, getWidth() / 46f));
        e.setTypeface(Typeface.MONOSPACE);
        e.setTextAlign(Paint.Align.LEFT);
        g.drawText("渲染错误: " + lastError, 12, getHeight() * 0.5f, e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        try {
            if (!interactive) return true;
            if (e.getAction() != MotionEvent.ACTION_DOWN) return true;
            int node = nearest(e.getX(), e.getY());
            if (node < 0) return true;
            if (listener != null) listener.onNodeTap(node);
            return true;
        } catch (Throwable t) {
            lastError = (t != null ? t.getClass().getSimpleName() : "err");
            invalidate();
            return true;
        }
    }
}
