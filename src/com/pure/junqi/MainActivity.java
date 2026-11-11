package com.pure.junqi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Random;

public class MainActivity extends Activity implements BoardView.Listener {

    private static final int MODE_AI = 0;
    private static final int MODE_PVP = 1;
    private static final String[] DIFF_LABELS = {"入门", "初级", "中级", "高级", "大师"};
    private static final String[] MODE_LABELS = {"翻棋（暗棋）", "明棋（全公开）"};
    private static final int[] MODE_VALUES = {Board.MODE_DARK, Board.MODE_OPEN};

    private FrameLayout root;
    private FrameLayout menuHolder;
    private BoardView boardView;
    private LinearLayout panelTop, navBar;
    private TextView titleView, statusView, infoView, banner;
    private Button btnUndo, btnHint, btnResign, btnRecord, btnRestart, btnOpt;
    private AlertDialog optionsDlg;

    private final Board board = new Board();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Engine aiEngine;
    private final Random rnd = new Random();

    private int mode = MODE_AI;
    private int playMode = Board.MODE_DARK;
    private int aiLevel = 2;
    private int humanSide = Board.RED;
    private int turn = Board.RED;
    private long seed = 0;

    private final ArrayList<HistoryEntry> history = new ArrayList<>();
    private final ArrayList<String> moveLog = new ArrayList<>();
    private int lastFrom = -1, lastTo = -1;
    private int selNode = -1;
    private ArrayList<Integer> selTargets = new ArrayList<>();
    private boolean gameOver = false, thinking = false;
    private int searchToken = 0, bannerToken = 0;

    private Prefs prefs;
    private boolean soundOn = true, pvpRotated = false;
    private int moveSpeed = 1;

    private LinearLayout column;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Crash.init(this);
        Thread.setDefaultUncaughtExceptionHandler((thread, t) -> {
            Crash.record("未捕获异常 @" + thread.getName(), t);
            try {
                Intent i = new Intent(MainActivity.this, CrashActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(i);
            } catch (Throwable ignored) {
            }
        });
        prefs = new Prefs(this);
        soundOn = prefs.sound;
        aiLevel = prefs.level;
        humanSide = prefs.side;
        playMode = prefs.playMode;
        pvpRotated = prefs.rotated;
        moveSpeed = prefs.moveSpeed;
        buildUi();
        registerBackCallback();
        showMainMenu();
    }

    // ---------------- 返回手势 ----------------

    private Object backCallback;

    private void registerBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            android.window.OnBackInvokedCallback cb = this::handleBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            backCallback = cb;
        } catch (Throwable t) {
            Crash.record("注册返回回调", t);
        }
    }

    @Override
    protected void onDestroy() {
        if (backCallback != null && Build.VERSION.SDK_INT >= 33) {
            try {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                        (android.window.OnBackInvokedCallback) backCallback);
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        boolean inGame = panelTop != null && panelTop.getVisibility() == View.VISIBLE;
        if (inGame) confirmExit();
        else { try { finishAffinity(); } catch (Throwable t) { finish(); } }
    }

    private void confirmExit() {
        new AlertDialog.Builder(this)
                .setTitle("退出对局")
                .setMessage("返回主菜单？本局进度将不保留。")
                .setPositiveButton("返回菜单", (d, w) -> showMainMenu())
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 界面 ----------------

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF2A1A0D);
        setContentView(root);

        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panelTop = new LinearLayout(this);
        panelTop.setOrientation(LinearLayout.VERTICAL);
        panelTop.setPadding(dp(14), dp(10), dp(14), dp(6));
        panelTop.setBackgroundColor(0xFF33220F);
        column.addView(panelTop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        panelTop.addView(row1);

        Button back = makeIconButton("‹");
        back.setOnClickListener(v -> { if (!thinking) confirmExit(); });
        row1.addView(back);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(10), 0, 0, 0);
        row1.addView(titleBox, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        titleView = new TextView(this);
        titleView.setTextColor(0xFFF3E5C8);
        titleView.setTextSize(16);
        titleView.setTypeface(Typeface.create("serif", Typeface.BOLD));
        titleBox.addView(titleView);

        statusView = new TextView(this);
        statusView.setTextColor(0xFFC0A883);
        statusView.setTextSize(12);
        titleBox.addView(statusView);

        btnOpt = makeIconButton("⚙");
        btnOpt.setOnClickListener(v -> showOptions());
        row1.addView(btnOpt);

        infoView = new TextView(this);
        infoView.setTextColor(0xFF9A8D77);
        infoView.setTextSize(11);
        infoView.setPadding(dp(2), dp(4), 0, 0);
        panelTop.addView(infoView);

        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setPadding(dp(8), dp(8), dp(8), dp(12));
        navBar.setBackgroundColor(0xFF33220F);
        navBar.setGravity(Gravity.CENTER);

        btnUndo = makeBarButton("悔棋");
        btnUndo.setOnClickListener(v -> undoMove());
        navBar.addView(btnUndo, barLp());

        btnHint = makeBarButton("提示");
        btnHint.setOnClickListener(v -> doHint());
        navBar.addView(btnHint, barLp());

        btnResign = makeBarButton("认输");
        btnResign.setOnClickListener(v -> resign());
        navBar.addView(btnResign, barLp());

        btnRecord = makeBarButton("棋谱");
        btnRecord.setOnClickListener(v -> showRecordDialog());
        navBar.addView(btnRecord, barLp());

        btnRestart = makeBarButton("重开");
        btnRestart.setOnClickListener(v -> newGame(mode, playMode, humanSide, aiLevel, newSeed(), true));
        navBar.addView(btnRestart, barLp());

        boardView = new BoardView(this);
        boardView.setListener(this);
        boardView.setMoveSpeed(moveSpeed);
        column.addView(boardView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        column.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        banner = new TextView(this);
        banner.setTextColor(0xFFF6E6C4);
        banner.setTextSize(14);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(14), dp(9), dp(14), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xDD3A2814);
        bg.setCornerRadius(dp(16));
        banner.setBackground(bg);
        banner.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        blp.topMargin = dp(96);
        root.addView(banner, blp);

        Snd.init(this);
        Snd.setEnabled(this, soundOn);
    }

    private LinearLayout.LayoutParams barLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        return lp;
    }

    private Button makeIconButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(20);
        b.setTextColor(0xFFF3E5C8);
        b.setPadding(0, 0, 0, dp(2));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFF55402A);
        gd.setCornerRadius(dp(10));
        b.setBackground(gd);
        b.setMinWidth(dp(36));
        b.setMinimumWidth(dp(36));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        return b;
    }

    private Button makeBarButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(0xFFF3E5C8);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFF55402A);
        gd.setCornerRadius(dp(12));
        gd.setStroke(dp(1), 0xFF6B5236);
        b.setBackground(gd);
        b.setPadding(dp(2), dp(8), dp(2), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setHeight(dp(50));
        return b;
    }

    // ---------------- 主菜单 ----------------

    private void showMainMenu() {
        searchToken++;
        thinking = false;
        gameOver = true;
        boardView.setInteractive(false);
        panelTop.setVisibility(View.GONE);
        navBar.setVisibility(View.GONE);
        boardView.setVisibility(View.GONE);
        banner.setVisibility(View.GONE);
        if (menuHolder != null && menuHolder.getParent() != null) root.removeView(menuHolder);
        menuHolder = new FrameLayout(this);
        root.addView(menuHolder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(22), dp(30), dp(22), dp(24));
        sv.addView(wrap);
        menuHolder.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView logo = new TextView(this);
        logo.setText("军棋");
        logo.setTextSize(34);
        logo.setTextColor(0xFFF0DCB0);
        logo.setTypeface(Typeface.create("serif", Typeface.BOLD));
        logo.setGravity(Gravity.CENTER);
        wrap.addView(logo);

        TextView sub = new TextView(this);
        sub.setText("陆战棋 · 翻棋 / 明棋 · 纯净离线版");
        sub.setTextSize(13);
        sub.setTextColor(0xFFB49B77);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(6), 0, dp(18));
        wrap.addView(sub);

        BoardView thumb = new BoardView(this);
        Board tb = new Board();
        tb.setup(20261105L, Board.MODE_OPEN);
        thumb.setBoard(tb);
        thumb.setInteractive(false);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(230));
        tp.setMargins(0, 0, 0, dp(18));
        wrap.addView(thumb, tp);

        wrap.addView(menuBig("人机对战", "和电脑下一盘 · 翻棋默认，难度与执子在棋局内设置",
                () -> newGame(MODE_AI, prefs.playMode, prefs.side, prefs.level, newSeed(), true)));
        wrap.addView(menuBig("双人对战", "同一台手机，两人轮流翻子 / 走子",
                () -> newGame(MODE_PVP, prefs.playMode, Board.RED, prefs.level, newSeed(), true)));
        wrap.addView(menuBig("棋谱", "导出 / 复制 / 导入棋谱，保存或复盘棋局", this::showRecordDialog));
        wrap.addView(menuBig("玩法说明", "军棋教程：棋子等级、铁路、行营、翻棋规则", this::showHelp));
        wrap.addView(menuBig("诊断信息", "查看上次崩溃原因，便于排查问题", () -> {
            Intent i = new Intent(MainActivity.this, CrashActivity.class);
            startActivity(i);
        }));

        TextView foot = new TextView(this);
        foot.setText("v1.3 · 全离线运行 · 无广告 · 无登录 · 不收集任何信息");
        foot.setTextSize(11);
        foot.setTextColor(0xFF8A7458);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(18), 0, dp(8));
        wrap.addView(foot);
    }

    private View menuBig(String title, String desc, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(13), dp(18), dp(13));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFF3D2A18);
        gd.setCornerRadius(dp(14));
        gd.setStroke(dp(1), 0xFF5A412A);
        box.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(11));
        box.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(18);
        t.setTextColor(0xFFF0DCB0);
        t.setTypeface(Typeface.create("serif", Typeface.BOLD));
        box.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(12);
        d.setTextColor(0xFFB49B77);
        d.setPadding(0, dp(3), 0, 0);
        box.addView(d);

        box.setOnClickListener(v -> action.run());
        return box;
    }

    private void showGameChrome() {
        if (menuHolder != null && menuHolder.getParent() != null) root.removeView(menuHolder);
        panelTop.setVisibility(View.VISIBLE);
        navBar.setVisibility(View.VISIBLE);
        boardView.setVisibility(View.VISIBLE);
    }

    // ---------------- 开局 ----------------

    private long newSeed() { return rnd.nextLong(); }

    private void newGame(int m, int pm, int hs, int lv, long sd, boolean autoStartAi) {
        this.mode = m;
        this.playMode = pm;
        this.humanSide = hs;
        this.aiLevel = lv;
        this.seed = sd;
        searchToken++;
        thinking = false;
        gameOver = false;
        selNode = -1;
        selTargets.clear();
        lastFrom = lastTo = -1;
        history.clear();
        moveLog.clear();

        board.setup(sd, pm);
        turn = Board.RED;           // 红方先行
        board.turn = turn;
        board.winner = 0;
        if (aiEngine == null) aiEngine = new Engine();
        aiEngine.resetHistory();   // 新局清空"来回横跳"记录

        boardView.clearHint();
        boardView.setSelection(-1, null);
        boardView.setLastMove(-1, -1);
        boardView.setFlipped(m == MODE_PVP && pvpRotated);
        boardView.setBoard(board);
        showGameChrome();
        updateStatus();
        Crash.step("开局 mode=" + m + " play=" + pm + " side=" + hs + " level=" + lv + " seed=" + sd);
        showMoveBanner(pm == Board.MODE_DARK ? "翻棋开局 · 红方先行" : "明棋开局 · 红方先行");

        boardView.setInteractive(!gameOver && isHumanTurn());
        if (autoStartAi && mode == MODE_AI && turn != humanSide) startAiTurn();
    }

    // ---------------- 交互 ----------------

    private boolean isHumanTurn() {
        if (gameOver) return false;
        return mode == MODE_AI ? turn == humanSide : true;
    }

    private int sideNow() { return mode == MODE_AI ? humanSide : turn; }

    @Override
    public void onNodeTap(int node) {
        if (thinking || gameOver || !isHumanTurn()) return;

        // 用户一开始操作就撤掉提示残影：提示只在「尚未落子」时有效，
        // 否则残影会与选中框/可走点叠加，让人误以为棋盘上多了一枚棋子。
        boardView.clearHint();

        int side = sideNow();
        int k = board.kind[node];

        if (k == 0) {
            // 空点：落点用当前局面实时校验，不依赖选中时缓存的 selTargets，
            // 防止局面变化后旧缓存把棋子引到不该去的位置。
            if (selNode >= 0 && board.moveTargets(selNode).contains(node)) {
                doMove(selNode, node);
            } else {
                clearSelection();
            }
            return;
        }

        if (!board.faceUp[node]) {
            // 暗子 → 翻子
            clearSelection();
            doFlip(node);
            return;
        }

        if (board.owner[node] == side) {
            // 己方明子 → 选中
            if (selNode == node) { clearSelection(); return; }
            selNode = node;
            selTargets = board.moveTargets(node);
            boardView.setSelection(node, selTargets);
            Snd.tap(this);
            if (selTargets.isEmpty()) {
                Toast.makeText(this, Board.KIND_NAME[k] + " 不可移动（地雷 / 军旗或铁路被堵）",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }

        // 敌方明子：同样用当前局面实时校验可攻击落点
        if (selNode >= 0 && board.moveTargets(selNode).contains(node)) {
            int out = board.predictOutcome(selNode, node);
            if (out == Board.OUT_LOSE || out == Board.OUT_BOTH) {
                confirmRiskyAttack(selNode, node, out);
            } else {
                doMove(selNode, node);
            }
        } else {
            if (board.isCamp(node)) {
                Toast.makeText(this, "行营内的棋子受保护，不能被攻击", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "先选中己方棋子，再点目标点", Toast.LENGTH_SHORT).show();
            }
            clearSelection();
        }
    }

    /** 必败 / 同归于尽的进攻先二次确认，避免误触把子送掉（AI 走子不走这条路径） */
    private void confirmRiskyAttack(int from, int to, int out) {
        String mine = Board.KIND_NAME[board.kind[from]];
        String foe = (board.owner[to] == Board.RED ? "红" : "蓝") + Board.KIND_NAME[board.kind[to]];
        String msg = (out == Board.OUT_BOTH)
                ? "你的 " + mine + " 会与 " + foe + " 同归于尽，双方各失去这枚棋子。\n确定要进攻吗？"
                : "你的 " + mine + " 打不过 " + foe + "，" + mine + " 将阵亡、" + foe + " 留在原地。\n确定要进攻吗？";
        new AlertDialog.Builder(this)
                .setTitle(out == Board.OUT_BOTH ? "同归于尽" : "劣势进攻")
                .setMessage(msg)
                .setPositiveButton("确定进攻", (dlg, w) -> {
                    if (!thinking && !gameOver && isHumanTurn()
                            && board.moveTargets(from).contains(to)) {
                        doMove(from, to);
                    } else {
                        clearSelection();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearSelection() {
        selNode = -1;
        selTargets.clear();
        boardView.clearSelection();
    }

    // ---------------- 动作执行（人机 / AI 共用，均以当前 turn 为执行方） ----------------

    private void doFlip(int node) {
        pushHistory();
        int k = board.flip(node);
        if (k == 0) { history.remove(history.size() - 1); return; }
        int who = turn;
        moveLog.add("F|" + node + "|" + who);
        Crash.step("翻子 " + colorName(who) + " (" + colStr(node) + "," + rowStr(node)
                + ")=" + Board.KIND_NAME[k] + " " + colorName(board.owner[node]));
        boardView.setLastMove(-1, -1);

        boardView.animateFlip(node, () -> {
            Snd.flip(this);
            showMoveBanner(colorName(who) + " 翻出 " + colorName(board.owner[node])
                    + " " + Board.KIND_NAME[k]);
            finishTurn();
        });
    }

    private void doMove(int from, int to) {
        pushHistory();
        int fk = board.kind[from], fo = board.owner[from];
        int tk = board.kind[to], toOwner = board.owner[to];
        int who = turn;

        ArrayList<Integer> rmNodes = new ArrayList<>();
        int res = board.attack(from, to, rmNodes);
        if (res == Board.RES_ILLEGAL) {
            history.remove(history.size() - 1);
            // 硬保险：绝不静默吞掉「走到己方棋子 / 行营 / 不连通」的落点
            Toast.makeText(this, "这一步不合法：目标不可到达，或该处是己方棋子 / 行营",
                    Toast.LENGTH_SHORT).show();
            clearSelection();
            return;
        }
        ArrayList<int[]> rmPieces = new ArrayList<>();
        for (int nd : rmNodes) {
            int k = (nd == from) ? fk : ((nd == to) ? tk : 0);
            int o = (nd == from) ? fo : ((nd == to) ? toOwner : 0);
            rmPieces.add(new int[]{nd, k, o});
        }

        moveLog.add("M|" + from + "|" + to + "|" + who);
        if (aiEngine != null) aiEngine.noteMove(from, to);   // 供 AI 反踱步
        String desc = describeMove(who, fk, fo, tk, toOwner, res, from, to);
        // 日志前缀已带方名，desc 里再带一次会重复；banner 仍用完整 desc
        String sidePrefix = colorName(who) + " ";
        String logDesc = desc.startsWith(sidePrefix) ? desc.substring(sidePrefix.length()) : desc;
        Crash.step("走子 " + colorName(who) + " (" + colStr(from) + "," + rowStr(from)
                + ")→(" + colStr(to) + "," + rowStr(to) + ") " + logDesc);
        clearSelection();
        boardView.setLastMove(-1, -1);

        boardView.animateMove(from, to, fk, fo, res, rmPieces, () -> {
            if (res == Board.RES_BOTH || fk == Board.BOMB || tk == Board.BOMB) Snd.boom(this);
            else if (rmPieces.size() >= 2) Snd.capture(this);
            else Snd.move(this);
            showMoveBanner(desc);
            lastFrom = from; lastTo = to;
            boardView.setLastMove(from, to);
            finishTurn();
        });
    }

    private String describeMove(int who, int fk, int fo, int tk, int toOwner,
                                int res, int from, int to) {
        String w = colorName(who);
        String a = Board.KIND_NAME[fk];
        if (tk == 0) return w + " " + a + " 移动";   // 外层日志已含坐标，避免重复
        String d = (toOwner == Board.RED ? "红" : "蓝") + Board.KIND_NAME[tk];
        switch (res) {
            case Board.RES_FLAG:
                return w + " " + a + " 扛旗！获胜";
            case Board.RES_BOTH:
                if (fk == Board.BOMB || tk == Board.BOMB) return "炸弹！" + w + " " + a + " 与 " + d + " 同归于尽";
                return w + " " + a + " 与 " + d + " 同归于尽";
            case Board.RES_WIN:
                if (tk == Board.MINE) return w + " 工兵挖掉地雷";
                return w + " " + a + " 吃掉 " + d;
            case Board.RES_LOSE:
                if (tk == Board.MINE) return w + " " + a + " 中雷阵亡";
                // 旧文案「营长 进攻 蓝司令 阵亡」读起来像司令阵亡；这里写明阵亡的是攻方
                return w + " " + a + " 撞 " + d + "，" + a + " 阵亡";
            default:
                return w + " " + a + " 移动";
        }
    }

    private void finishTurn() {
        turn = Board.opposite(turn);
        board.turn = turn;
        updateStatus();
        int w = board.checkWinner();
        if (w != 0) { endGame(w, reasonFor(w)); return; }
        boardView.setInteractive(!gameOver && isHumanTurn());
        if (mode == MODE_AI && turn != humanSide) startAiTurn();
    }

    private String reasonFor(int w) {
        if (!hasFlagOnBoard(Board.opposite(w))) return "军旗被扛走";
        return "对方已无可动棋子";
    }

    private boolean hasFlagOnBoard(int c) {
        for (int i = 0; i < Board.N; i++)
            if (board.kind[i] == Board.FLAG && board.owner[i] == c) return true;
        return false;
    }

    // ---------------- AI 回合 ----------------

    private void startAiTurn() {
        if (gameOver || mode != MODE_AI || turn == humanSide) return;
        thinking = true;
        boardView.setInteractive(false);
        updateStatus();
        final int token = ++searchToken;
        final int side = turn;
        final Board snapshot = board.clone();
        Thread t = new Thread(() -> {
            try {
                if (aiEngine == null) aiEngine = new Engine();
                int mv = aiEngine.search(aiLevel, side, snapshot);
                long wait = moveSpeed == 0 ? 620 : (moveSpeed == 2 ? 240 : 420);
                Thread.sleep(wait);
                final int m = mv;
                ui.post(() -> {
                    try {
                        if (token != searchToken) return;
                        thinking = false;
                        if (m == Engine.NO_MOVE) {
                            // 无动作：判负
                            endGame(Board.opposite(side), "电脑无棋可走");
                            return;
                        }
                        Crash.step("AI 动作 " + (Engine.isFlip(m) ? "翻子" : "走子") + " side=" + side);
                        if (Engine.isFlip(m)) doFlip(Engine.flipNode(m));
                        else doMove(Engine.moveFrom(m), Engine.moveTo(m));
                    } catch (Throwable ex) {
                        Crash.record("AI落子", ex);
                    }
                });
            } catch (Throwable ex) {
                Crash.record("AI思考", ex);
            }
        }, "ai-think");
        t.setPriority(Thread.NORM_PRIORITY);
        t.start();
    }

    // ---------------- 终局 / 认输 ----------------

    private void endGame(int w, String reason) {
        gameOver = true;
        board.winner = w;
        thinking = false;
        searchToken++;
        boardView.setInteractive(false);
        clearSelection();
        if (mode == MODE_AI) {
            if (w == humanSide) Snd.win(this); else Snd.lose(this);
        }
        updateStatus();
        String msg = colorName(w) + " 获胜\n" + reason
                + (mode == MODE_AI ? (w == humanSide ? "\n\n恭喜，你赢了！" : "\n\n再来一局？") : "");
        new AlertDialog.Builder(this)
                .setTitle("对局结束")
                .setMessage(msg)
                .setPositiveButton("再来一局", (d, x) ->
                        newGame(mode, playMode, humanSide, aiLevel, newSeed(), true))
                .setNegativeButton("返回菜单", (d, x) -> showMainMenu())
                .setCancelable(false)
                .show();
    }

    private void resign() {
        if (gameOver || history.isEmpty() && moveLog.isEmpty()) {
            Toast.makeText(this, "对局尚未开始", Toast.LENGTH_SHORT).show();
            return;
        }
        final int loser = (mode == MODE_AI) ? humanSide : turn;
        new AlertDialog.Builder(this)
                .setTitle("认输")
                .setMessage(colorName(loser) + " 认输，" + colorName(Board.opposite(loser)) + " 获胜？")
                .setPositiveButton("认输", (d, w) -> endGame(Board.opposite(loser), "认输"))
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 悔棋 ----------------

    private static class HistoryEntry {
        Board snap;
        int turn, winner, from, to, logSize;
    }

    private void pushHistory() {
        HistoryEntry he = new HistoryEntry();
        he.snap = board.clone();
        he.turn = turn;
        he.winner = board.winner;
        he.from = lastFrom;
        he.to = lastTo;
        he.logSize = moveLog.size();
        history.add(he);
    }

    private void undoMove() {
        if (thinking || history.isEmpty()) return;
        if (mode == MODE_AI) {
            // 退回到玩家回合（通常连退两手）
            while (!history.isEmpty()) {
                HistoryEntry he = history.remove(history.size() - 1);
                restoreFrom(he);
                if (turn == humanSide) break;
            }
        } else {
            HistoryEntry he = history.remove(history.size() - 1);
            restoreFrom(he);
        }
        gameOver = false;
        searchToken++;
        if (aiEngine != null) aiEngine.resetHistory();   // 退回后历史失效
        clearSelection();
        boardView.clearHint();
        boardView.setBoard(board);
        boardView.setLastMove(lastFrom, lastTo);
        updateStatus();
        showMoveBanner("已悔棋");
        // 悔棋后若轮到电脑（如玩家执蓝后行、或退回多手），必须重新触发 AI，否则会卡住
        if (mode == MODE_AI && turn != humanSide) {
            startAiTurn();
        } else {
            boardView.setInteractive(!gameOver && isHumanTurn());
        }
    }

    private void restoreFrom(HistoryEntry he) {
        board.copyFrom(he.snap);
        turn = he.turn;
        lastFrom = he.from; lastTo = he.to;
        while (moveLog.size() > he.logSize) moveLog.remove(moveLog.size() - 1);
    }

    // ---------------- 提示 ----------------

    private void doHint() {
        if (thinking || gameOver || !isHumanTurn()) return;
        thinking = true;
        updateStatus();
        final int token = ++searchToken;
        final int side = sideNow();
        final Board snapshot = board.clone();
        Thread t = new Thread(() -> {
            Engine e = new Engine();
            int mv = e.search(4, side, snapshot);
            ui.post(() -> {
                if (token != searchToken) { thinking = false; return; }
                thinking = false;
                if (mv == Engine.NO_MOVE) {
                    Toast.makeText(MainActivity.this, "当前无合适着法", Toast.LENGTH_SHORT).show();
                } else if (Engine.isFlip(mv)) {
                    int node = Engine.flipNode(mv);
                    boardView.showHint(node, -1, side);
                    Toast.makeText(MainActivity.this,
                            "提示：" + colorName(side) + " 建议翻开 (" + colStr(node) + "," + rowStr(node) + ")",
                            Toast.LENGTH_LONG).show();
                } else {
                    int from = Engine.moveFrom(mv), to = Engine.moveTo(mv);
                    boardView.showHint(from, to, side);
                    Toast.makeText(MainActivity.this,
                            "提示：" + colorName(side) + " 建议 " + Board.KIND_NAME[board.visibleKind(from)]
                                    + " (" + colStr(from) + "," + rowStr(from) + ") → ("
                                    + colStr(to) + "," + rowStr(to) + ")\n"
                                    + "棋盘上金色空心框是「建议落点」标记，不是棋子",
                            Toast.LENGTH_LONG).show();
                }
                boardView.setInteractive(!gameOver && isHumanTurn());
                updateStatus();
            });
        }, "hint");
        t.start();
    }

    // ---------------- 棋谱 ----------------

    private String buildRecord() {
        StringBuilder sb = new StringBuilder();
        sb.append("JQ1|").append(seed).append("|").append(playMode)
                .append("|").append(mode).append("|").append(humanSide)
                .append("|").append(aiLevel).append("\n");
        for (String s : moveLog) sb.append(s).append("\n");
        return sb.toString();
    }

    private void showRecordDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        sv.addView(box);

        TextView tg = new TextView(this);
        tg.setText("当前棋谱（JQ1 格式）");
        tg.setTextSize(13);
        tg.setTextColor(0xFFB49B77);
        box.addView(tg);

        TextView rec = new TextView(this);
        rec.setText(buildRecord());
        rec.setTextSize(11);
        rec.setTextColor(0xFFE8D6B4);
        rec.setTypeface(Typeface.MONOSPACE);
        rec.setTextIsSelectable(true);
        box.addView(rec);

        Button copy = new Button(this);
        copy.setText("复制棋谱");
        copy.setAllCaps(false);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("junqi", buildRecord()));
            Toast.makeText(this, "已复制棋谱", Toast.LENGTH_SHORT).show();
        });
        box.addView(copy);

        TextView ig = new TextView(this);
        ig.setText("粘贴棋谱导入（将从该局面继续）");
        ig.setTextSize(13);
        ig.setTextColor(0xFFB49B77);
        ig.setPadding(0, dp(12), 0, dp(4));
        box.addView(ig);

        EditText et = new EditText(this);
        et.setHint("在此粘贴 JQ1 棋谱…");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(3);
        et.setTextSize(11);
        et.setTypeface(Typeface.MONOSPACE);
        box.addView(et);

        Button imp = new Button(this);
        imp.setText("导入棋谱");
        imp.setAllCaps(false);
        imp.setOnClickListener(v -> {
            String s = et.getText().toString();
            if (importRecord(s)) {
                Toast.makeText(this, "导入成功", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "棋谱格式不正确（需 JQ1 开头）", Toast.LENGTH_LONG).show();
            }
        });
        box.addView(imp);

        new AlertDialog.Builder(this)
                .setTitle("棋谱")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private boolean importRecord(String text) {
        if (text == null || !text.trim().startsWith("JQ1|")) return false;
        String[] lines = text.trim().split("\\n");
        String[] h = lines[0].trim().split("\\|");
        if (h.length < 6) return false;
        try {
            long sd = Long.parseLong(h[1]);
            int pm = Integer.parseInt(h[2]);
            int m = Integer.parseInt(h[3]);
            int hs = Integer.parseInt(h[4]);
            int lv = Integer.parseInt(h[5]);
            if (pm != Board.MODE_DARK && pm != Board.MODE_OPEN) return false;
            if (m != MODE_AI && m != MODE_PVP) return false;

            newGame(m, pm, hs, lv, sd, false);
            ArrayList<String> logs = new ArrayList<>();
            int lastColor = -1;
            for (int i = 1; i < lines.length; i++) {
                String ln = lines[i].trim();
                if (ln.isEmpty()) continue;
                String[] f = ln.split("\\|");
                if (f[0].equals("F") && f.length >= 3) {
                    int node = Integer.parseInt(f[1]);
                    int c = Integer.parseInt(f[2]);
                    if (board.flip(node) == 0) return false;
                    logs.add(ln);
                    lastColor = c;
                } else if (f[0].equals("M") && f.length >= 4) {
                    int from = Integer.parseInt(f[1]), to = Integer.parseInt(f[2]);
                    int c = Integer.parseInt(f[3]);
                    int res = board.attack(from, to, null);
                    if (res == Board.RES_ILLEGAL) return false;
                    logs.add(ln);
                    lastColor = c;
                    lastFrom = from; lastTo = to;
                } else {
                    return false;
                }
            }
            moveLog.clear();
            moveLog.addAll(logs);
            turn = (lastColor > 0) ? Board.opposite(lastColor) : Board.RED;
            board.turn = turn;
            boardView.setBoard(board);
            boardView.setLastMove(lastFrom, lastTo);
            Crash.step("导入棋谱 " + logs.size() + " 手");
            int w = board.checkWinner();
            gameOver = (w != 0);
            updateStatus();
            if (gameOver) {
                boardView.setInteractive(false);
                Toast.makeText(this, "该棋谱已是一局终盘", Toast.LENGTH_SHORT).show();
            } else if (mode == MODE_AI && turn != humanSide) {
                startAiTurn();
            } else {
                boardView.setInteractive(!gameOver && isHumanTurn());
            }
            return true;
        } catch (Throwable t) {
            Crash.record("导入棋谱", t);
            return false;
        }
    }

    // ---------------- 选项抽屉 ----------------

    private void showOptions() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(10));

        box.addView(menuRow("局势统计", "查看双方已翻开棋子与剩余暗子", () -> {
            if (optionsDlg != null) optionsDlg.dismiss();
            showEstimate();
        }));

        if (mode == MODE_AI) {
            TextView hl = new TextView(this);
            hl.setText("电脑难度（改后即时生效）");
            hl.setTextSize(13);
            hl.setTextColor(0xFFB49B77);
            hl.setPadding(0, dp(12), 0, 0);
            box.addView(hl);
            box.addView(makeSeg(DIFF_LABELS, aiLevel, idx -> {
                aiLevel = idx;
                prefs.level = idx;
                prefs.save();
                updateStatus();
            }));

            TextView hs = new TextView(this);
            hs.setText("执子（切换将重开本局）");
            hs.setTextSize(13);
            hs.setTextColor(0xFFB49B77);
            hs.setPadding(0, dp(12), 0, 0);
            box.addView(hs);
            box.addView(makeSeg(new String[]{"执红先行", "执蓝后行"},
                    humanSide == Board.RED ? 0 : 1, idx -> {
                        int side = idx == 0 ? Board.RED : Board.BLUE;
                        if (side != humanSide) {
                            humanSide = side;
                            prefs.side = side;
                            prefs.save();
                            newGame(mode, playMode, humanSide, aiLevel, newSeed(), true);
                            Toast.makeText(this, side == Board.RED
                                    ? "已切换为执红先行，重新开局" : "已切换为执蓝后行，重新开局",
                                    Toast.LENGTH_SHORT).show();
                            if (optionsDlg != null) optionsDlg.dismiss();
                        }
                    }));
        }

        TextView hpm = new TextView(this);
        hpm.setText("玩法（切换将重开本局）");
        hpm.setTextSize(13);
        hpm.setTextColor(0xFFB49B77);
        hpm.setPadding(0, dp(12), 0, 0);
        box.addView(hpm);
        int pmSel = 0;
        for (int i = 0; i < MODE_VALUES.length; i++) if (MODE_VALUES[i] == playMode) pmSel = i;
        box.addView(makeSeg(MODE_LABELS, pmSel, idx -> {
            int pm = MODE_VALUES[idx];
            if (pm != playMode) {
                playMode = pm;
                prefs.playMode = pm;
                prefs.save();
                newGame(mode, playMode, humanSide, aiLevel, newSeed(), true);
                Toast.makeText(this, pm == Board.MODE_DARK
                        ? "已切换为翻棋（暗棋）" : "已切换为明棋（全公开）", Toast.LENGTH_SHORT).show();
                if (optionsDlg != null) optionsDlg.dismiss();
            }
        }));

        TextView hsound = new TextView(this);
        hsound.setText("音效");
        hsound.setTextSize(13);
        hsound.setTextColor(0xFFB49B77);
        hsound.setPadding(0, dp(12), 0, 0);
        box.addView(hsound);
        box.addView(makeToggle("音效开关", soundOn, on -> {
            soundOn = on;
            prefs.sound = on;
            prefs.save();
            Snd.setEnabled(this, on);
        }));

        TextView hsp = new TextView(this);
        hsp.setText("动画速度（看不清可调慢）");
        hsp.setTextSize(13);
        hsp.setTextColor(0xFFB49B77);
        hsp.setPadding(0, dp(12), 0, 0);
        box.addView(hsp);
        box.addView(makeSeg(new String[]{"慢", "中", "快"},
                moveSpeed == 0 ? 0 : (moveSpeed == 2 ? 2 : 1), idx -> {
                    moveSpeed = idx == 0 ? 0 : (idx == 2 ? 2 : 1);
                    prefs.moveSpeed = moveSpeed;
                    prefs.save();
                    boardView.setMoveSpeed(moveSpeed);
                }));

        if (mode == MODE_PVP) {
            TextView hrot = new TextView(this);
            hrot.setText("旋转棋盘（面对面时开启）");
            hrot.setTextSize(13);
            hrot.setTextColor(0xFFB49B77);
            hrot.setPadding(0, dp(12), 0, 0);
            box.addView(hrot);
            box.addView(makeToggle("棋盘旋转180°", pvpRotated, on -> {
                pvpRotated = on;
                prefs.rotated = on;
                prefs.save();
                boardView.setFlipped(on);
            }));
        }

        box.addView(menuRow("玩法说明", "打开军棋教程", () -> {
            if (optionsDlg != null) optionsDlg.dismiss();
            showHelp();
        }));

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(mode == MODE_AI ? "对局选项" : "选项")
                .setView(box)
                .setPositiveButton("完成", null)
                .create();
        optionsDlg = dlg;
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showEstimate() {
        int rUp = 0, bUp = 0;
        double rVal = 0, bVal = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Board.N; i++) {
            if (!board.faceUp[i] || board.kind[i] == 0) continue;
            if (board.owner[i] == Board.RED) { rUp++; rVal += rankVal(board.kind[i]); }
            else { bUp++; bVal += rankVal(board.kind[i]); }
        }
        sb.append("红方明子 ").append(rUp).append(" 枚　战力 ").append((int) rVal).append("\n");
        sb.append("蓝方明子 ").append(bUp).append(" 枚　战力 ").append((int) bVal).append("\n");
        sb.append("剩余暗子 ").append(board.darkNodes().size()).append(" 枚\n\n");
        sb.append(rVal > bVal ? "红方明面占优" : (bVal > rVal ? "蓝方明面占优" : "明面均势"));
        sb.append("\n\n（仅统计已翻开棋子，暗子不计，仅供参考）");
        new AlertDialog.Builder(this)
                .setTitle("局势统计")
                .setMessage(sb.toString())
                .setPositiveButton("知道了", null)
                .show();
    }

    private double rankVal(int k) {
        if (k == Board.FLAG) return 60;
        if (k == Board.BOMB) return 20;
        if (k == Board.MINE) return 6;
        return Board.KIND_RANK[k] * 4 + 4;
    }

    private View menuRow(String title, String desc, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(11), dp(16), dp(11));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFF3D2A18);
        gd.setCornerRadius(dp(12));
        gd.setStroke(dp(1), 0xFF5A412A);
        box.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(2));
        box.setLayoutParams(lp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(0xFFF0DCB0);
        t.setTypeface(Typeface.create("serif", Typeface.BOLD));
        box.addView(t);
        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(12);
        d.setTextColor(0xFFB49B77);
        d.setPadding(0, dp(3), 0, 0);
        box.addView(d);
        box.setOnClickListener(v -> action.run());
        return box;
    }

    private interface IntCho { void onChoose(int idx); }
    private interface TogCho { void onToggle(boolean on); }

    private LinearLayout makeSeg(String[] labels, int selected, IntCho cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(6), 0, 0);
        final Button[] btns = new Button[labels.length];
        for (int i = 0; i < labels.length; i++) {
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setAllCaps(false);
            b.setTextSize(12);
            b.setPadding(dp(2), dp(6), dp(2), dp(6));
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            b.setLayoutParams(lp);
            final int idx = i;
            b.setOnClickListener(v -> {
                for (int j = 0; j < btns.length; j++) paintSegBtn(btns[j], j == idx);
                cb.onChoose(idx);
            });
            paintSegBtn(b, i == selected);
            btns[i] = b;
            row.addView(b);
        }
        return row;
    }

    private void paintSegBtn(Button b, boolean on) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(on ? 0xFF9A6A2A : 0xFF46321E);
        gd.setCornerRadius(dp(9));
        gd.setStroke(dp(1), on ? 0xFFE0B45C : 0xFF5A412A);
        b.setBackground(gd);
        b.setTextColor(on ? 0xFFFFEBC4 : 0xFFC0A883);
    }

    private View makeToggle(String label, boolean on, TogCho cb) {
        final Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, 0);
        b.setLayoutParams(lp);
        final boolean[] state = {on};
        paintToggle(b, label, state[0]);
        b.setOnClickListener(v -> {
            state[0] = !state[0];
            paintToggle(b, label, state[0]);
            cb.onToggle(state[0]);
        });
        return b;
    }

    private void paintToggle(Button b, String label, boolean on) {
        b.setText(label + "　" + (on ? "● 开" : "○ 关"));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(on ? 0xFF4A5A32 : 0xFF46321E);
        gd.setCornerRadius(dp(10));
        b.setBackground(gd);
        b.setTextColor(0xFFF0DCB0);
    }

    // ---------------- 教程 ----------------

    private void showHelp() {
        String txt =
                "【一、棋盘】\n"
                + "标准陆战棋棋盘为 12 行 × 5 列，共 60 个交叉点，上下各 6 行为一方阵地，中间是「前线」。\n"
                + "· 兵站（小圆点）：可摆放、可通行的普通点位。\n"
                + "· 行营（带斜线的圆）：共 10 个，初始为空。棋子进入行营后受保护，敌方不能攻击它；行营带对角斜线，可斜进斜出。\n"
                + "· 大本营（双框「本」）：共 4 个，位于双方底线。按官方规则，军旗必须放在本方大本营之一；进入大本营的棋子不能再移动。\n"
                + "· 公路（细线）：相邻点之间一步可达；前线只有左、中、右三条通道连通。\n"
                + "· 铁路（双粗线）：两条纵向贯通全盘、四条横向贯通左右。棋子沿铁路可一次直线走多格（不能越子、不能拐弯）；工兵例外，可沿铁路网任意拐弯。\n\n"

                + "【二、棋子与等级】\n"
                + "每方 25 枚：司令、军长各 1；师长、旅长、团长、营长、炸弹各 2；连长、排长、工兵、地雷各 3；军旗 1。\n"
                + "战力从高到低：司令 > 军长 > 师长 > 旅长 > 团长 > 营长 > 连长 > 排长 > 工兵。大子吃小子，同级相遇同归于尽。\n\n"

                + "【三、特殊棋子】\n"
                + "· 炸弹：与任何棋子相遇都同归于尽（双方一起消失）。\n"
                + "· 地雷：不能移动。工兵可以「挖雷」（地雷消失、工兵进占）；其他棋子碰地雷则攻击方阵亡，地雷留在原地；炸弹与地雷同归于尽。\n"
                + "· 军旗：不能移动，按官方规则必须放在本方大本营；一旦被对方棋子碰到即被「扛走」，该方立即判负。\n"
                + "· 工兵：唯一能沿铁路任意拐弯的棋子，也是唯一能挖地雷的棋子，残局价值很高。\n\n"

                + "【四、翻棋玩法（默认）】\n"
                + "按官方布阵规则，双方各 25 子布于己方半场后全部背面朝上扣放；10 个行营留空。\n"
                + "· 红方先行，双方轮流行动，每回合二选一：① 翻开任意一枚暗子；② 移动己方一枚已翻开的明子。\n"
                + "· 阵营按半场固定：红方在下半场、蓝方在上半场。翻开己方半场的暗子即归己方，翻开对方半场的暗子即归对方——翻哪一枚、何时翻，仍是重要博弈。\n"
                + "· 暗子不能被移动、攻击或穿过，只能被翻开；它同时也是铁路与公路上的障碍。\n"
                + "· 明子才能走子与吃子；点自己的明子会高亮显示所有可走点与可攻击目标。\n"
                + "  绿色小圆点＝可走的空点；红圈叉＝能打赢的敌方明子；橙圈感叹号并标「必败 / 同归」＝打不过或会同归于尽，点下去会先弹确认，避免误送子。\n\n"

                + "【五、明棋玩法】\n"
                + "布阵规则与翻棋完全相同，区别只是所有棋子开局即正面朝上、没有翻子阶段，直接调兵遣将。适合想练纯策略、熟悉铁路与战术时使用。\n\n"

                + "【六、胜负】\n"
                + "· 扛走对方军旗即获胜；\n"
                + "· 暗子全部翻开后，若一方棋子被吃光或再无任何可走棋，判负；\n"
                + "· 也可随时点「认输」结束。\n\n"

                + "【七、官方标准规则与本版约定】\n"
                + "布阵（已严格遵循）：军旗只能放本方大本营；3 枚地雷只能放本方最后两行；2 枚炸弹不能放本方第一排；行营不布子。\n"
                + "行棋（已严格遵循）：军旗与地雷不能移动；进入大本营的棋子不能再移动；行营是安全区、营内棋子每次只走一步；公路走一步，铁路直线不限步且不能拐直角弯（工兵可沿铁路任意拐弯）；行营受保护，敌方不能攻击营内棋子。\n"
                + "吃子（已严格遵循）：司令>军长>师长>旅长>团长>营长>连长>排长>工兵，大吃小、同级同归于尽；工兵可挖地雷，其它棋子碰雷阵亡、地雷留存；炸弹与任何棋子同归于尽；任何棋子都能扛军旗。\n"
                + "为适配单机离线（无需裁判、无联网），本版作如下约定：红方先行、阵营按半场固定而不采用民间翻棋的「首翻定色」与全盘混洗（否则军旗会随机跑到对方半场）；炸弹碰到军旗按扛旗判胜；不含「司令阵亡亮军旗」等仅适用于带裁判暗棋的条款。这些约定已写入内核，人机与双人完全一致。\n\n"

                + "【八、功能速查】\n"
                + "· 悔棋：撤回一步（人机模式连同电脑一手一起退回）。\n"
                + "· 提示：文字给出建议着法；棋盘上用金色呼吸圈、连线与空心「落点」框标出位置。\n"
                + "  空心框只是标记，不是棋子——该点在落子前是空的，点过去即为走子；一开始操作提示就会消失。\n"
                + "· 攻防提示：橙圈目标代表劣势进攻，落子前二次确认；战报文案写明「谁阵亡」，不再有歧义。\n"
                + "· 人机模式：军旗未翻开时，电脑也会按「军旗必在大本营」这一公开规则布防回撤，不会倾巢而出。\n"
                + "· 认输：直接判对方获胜，含确认。\n"
                + "· 棋谱：导出 / 复制当前棋谱，或粘贴 JQ1 格式棋谱导入复盘（含随机种子，可完整重演）。\n"
                + "· 选项：难度、执子先行、翻棋/明棋、音效、动画速度、双人旋转棋盘、局势统计。\n"
                + "· 重开：立刻开新局（新随机布局）。\n\n"

                + "【九、隐私】\n"
                + "本应用完全离线，无广告、无登录、不联网、不申请任何权限、不收集任何数据。";

        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(14);
        tv.setTextColor(0xFFEADCC0);
        tv.setLineSpacing(dp(3), 1.15f);
        tv.setPadding(dp(20), dp(16), dp(20), dp(16));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("军棋教程")
                .setView(sv)
                .setPositiveButton("知道了", null)
                .show();
    }

    // ---------------- 状态 ----------------

    private void updateStatus() {
        titleView.setText("军棋 · " + (playMode == Board.MODE_DARK ? "翻棋" : "明棋"));
        String st;
        if (gameOver) st = "对局结束";
        else if (thinking) st = "电脑思考中…";
        else {
            st = "轮到 " + colorName(turn);
            if (mode == MODE_AI) st += (turn == humanSide ? "（你）" : "（电脑）");
        }
        statusView.setText(st);

        int rUp = 0, bUp = 0;
        for (int i = 0; i < Board.N; i++) {
            if (board.faceUp[i] && board.kind[i] != 0) {
                if (board.owner[i] == Board.RED) rUp++; else bUp++;
            }
        }
        infoView.setText("第 " + moveLog.size() + " 手 · 红明子 " + rUp + " · 蓝明子 " + bUp
                + " · 暗子 " + board.darkNodes().size()
                + " · " + (mode == MODE_AI ? "难度 " + DIFF_LABELS[aiLevel] : "双人对战"));
    }

    private void showMoveBanner(String s) {
        banner.setText(s);
        banner.setVisibility(View.VISIBLE);
        banner.bringToFront();
        final int t = ++bannerToken;
        ui.postDelayed(() -> {
            if (t == bannerToken) banner.setVisibility(View.GONE);
        }, 2200);
    }

    private String colorName(int c) { return c == Board.RED ? "红方" : "蓝方"; }
    private int colStr(int node) { return board.colOf(node) + 1; }
    private int rowStr(int node) { return board.rowOf(node) + 1; }

    // ---------------- 偏好 ----------------

    private static class Prefs {
        int level = 2;
        int playMode = Board.MODE_DARK;
        int side = Board.RED;
        int moveSpeed = 1;
        boolean sound = true;
        boolean rotated = false;
        final SharedPreferences sp;

        Prefs(Context c) {
            sp = c.getSharedPreferences("junqi", Context.MODE_PRIVATE);
            level = sp.getInt("level", 2);
            playMode = sp.getInt("playMode", Board.MODE_DARK);
            side = sp.getInt("side", Board.RED);
            moveSpeed = sp.getInt("moveSpeed", 1);
            sound = sp.getBoolean("sound", true);
            rotated = sp.getBoolean("rotated", false);
        }

        void save() {
            sp.edit()
                    .putInt("level", level)
                    .putInt("playMode", playMode)
                    .putInt("side", side)
                    .putInt("moveSpeed", moveSpeed)
                    .putBoolean("sound", sound)
                    .putBoolean("rotated", rotated)
                    .apply();
        }
    }
}
