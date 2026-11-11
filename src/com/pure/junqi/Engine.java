package com.pure.junqi;

import java.util.ArrayList;
import java.util.Random;

/**
 * 军棋 AI（轻量启发式，无深度搜索）。
 *
 * 公平性：只通过 Board.visibleKind / visibleOwner 或 faceUp 判断读取信息，绝不读取暗子的真实身份。
 * 官方布阵下"暗子归哪一方"由其所在半场决定（红下半 / 蓝上半），这是公开规则信息，
 * AI 可据此判断翻子归属，但仍不知道暗子的兵种，不算偷看。
 *
 * 动作编码（int）：
 *   flip  -> -(node+1)        （负数）
 *   move  -> from*64 + to     （非负，from/to 均 < 60）
 *   none  -> NO_MOVE
 */
public final class Engine {

    public static final int NO_MOVE = Integer.MIN_VALUE;
    public static final int PASS = -100000; // 占位（军棋无虚手，保留兼容）

    private final Random rnd = new Random();

    /** 最近若干手的 (from,to)，仅由真实对局写入，用于消除"来回横跳" */
    private final ArrayList<int[]> recent = new ArrayList<>();

    public static boolean isFlip(int mv) { return mv < 0 && mv != NO_MOVE; }
    public static int flipNode(int mv) { return -mv - 1; }
    public static int moveFrom(int mv) { return mv / 64; }
    public static int moveTo(int mv) { return mv % 64; }
    public static int encodeMove(int from, int to) { return from * 64 + to; }
    public static int encodeFlip(int node) { return -(node + 1); }

    /** 记录一手真实走子（翻子不必记，翻子不构成来回） */
    public void noteMove(int from, int to) {
        recent.add(new int[]{from, to});
        if (recent.size() > 8) recent.remove(0);
    }

    /** 新局 / 悔棋 / 导入棋谱后清空历史 */
    public void resetHistory() { recent.clear(); }

    private double repetitionPenalty(int from, int to) {
        if (recent.isEmpty()) return 0;
        double pen = 0;
        for (int[] r : recent) {
            if (r[0] == to && r[1] == from) pen += 48;        // 原路返回
            else if (r[0] == from && r[1] == to) pen += 34;    // 同一动作重复
        }
        return pen;
    }

    /** 子力价值（军旗极高） */
    private static double pieceValue(int k) {
        switch (k) {
            case Board.CMD: return 100;
            case Board.GEN: return 78;
            case Board.DIV: return 60;
            case Board.BRG: return 48;
            case Board.REG: return 38;
            case Board.BAT: return 30;
            case Board.COM: return 23;
            case Board.PLA: return 17;
            case Board.ENG: return 34;   // 能挖雷 + 铁路机动
            case Board.MINE: return 20;  // 不可动
            case Board.BOMB: return 46;
            case Board.FLAG: return 1000;
            default: return 0;
        }
    }

    /** 找某一方已翻开的军旗节点，无则 -1（只看明子） */
    private static int visibleFlag(Board b, int color) {
        for (int i = 0; i < Board.N; i++) {
            if (b.faceUp[i] && b.kind[i] == Board.FLAG && b.owner[i] == color) return i;
        }
        return -1;
    }

    /**
     * 该方军旗可能所在的节点。
     * 官方规则：军旗只在本方两个大本营之一——这是公开信息，不需要读暗子真值。
     * 已翻开的明军旗直接返回该点；否则把本方两个大本营都作为候选一并布防。
     * 翻棋开局 50 枚全是暗子，旧版护旗只在明军旗出现后才生效，往往来不及回防。
     */
    private static int[] flagSites(Board b, int color) {
        int f = visibleFlag(b, color);
        if (f >= 0) return new int[]{f};
        int bottom = (color == Board.RED) ? Board.ROWS - 1 : 0;
        ArrayList<Integer> a = new ArrayList<>();
        for (int i = 0; i < Board.N; i++) {
            if (b.isHQ(i) && b.rowOf(i) == bottom) a.add(i);
        }
        int[] r = new int[a.size()];
        for (int i = 0; i < r.length; i++) r[i] = a.get(i);
        return r;
    }

    /** 节点到最近「军旗候选点」的曼哈顿距离（仅用于比较远近，不等同真实步数） */
    private static int siteDist(Board b, int node, int[] sites) {
        int best = 99;
        for (int s : sites) {
            int d = Math.abs(b.colOf(node) - b.colOf(s)) + Math.abs(b.rowOf(node) - b.rowOf(s));
            if (d < best) best = d;
        }
        return best;
    }

    /** 敌方明子能否一步扛到任一军旗候选点（用 moveTargets 复核，自动排除不可动/被挡） */
    private static boolean canTakeSite(Board b, int enemyNode, int[] sites) {
        ArrayList<Integer> ts = b.moveTargets(enemyNode);
        for (int s : sites) if (ts.contains(s)) return true;
        return false;
    }

    /** 有多少个军旗候选点正被敌方明子一步可扛（大本营不在铁路线上，只需查其公路邻居） */
    private static int threatenedSites(Board b, int color, int[] sites) {
        int opp = Board.opposite(color), n = 0;
        for (int s : sites) {
            boolean hit = false;
            for (int nb : b.road[s]) {
                if (!b.faceUp[nb] || b.kind[nb] == 0 || b.owner[nb] != opp) continue;
                int k = b.kind[nb];
                if (k == Board.MINE || k == Board.FLAG) continue;   // 不可移动
                if (b.moveTargets(nb).contains(s)) { hit = true; break; }
            }
            if (hit) n++;
        }
        return n;
    }

    /**
     * 老家压力 0..4：敌方有战斗力的明子逼近本方大本营，而己方附近无人护驾时升高。
     * 只看已翻开的明子与静态大本营坐标，绝不读暗子真值。
     */
    private static int homePressure(Board b, int color, int[] sites) {
        int opp = Board.opposite(color);
        int minEnemy = 99, minGuard = 99;
        for (int i = 0; i < Board.N; i++) {
            if (!b.faceUp[i] || b.kind[i] == 0) continue;
            int k = b.kind[i];
            if (k == Board.MINE || k == Board.FLAG || k == Board.BOMB) continue;
            if (Board.KIND_RANK[k] < 3) continue;      // 排长 / 工兵不算压迫
            int d = siteDist(b, i, sites);
            if (b.owner[i] == opp) {
                if (d < minEnemy) minEnemy = d;
            } else if (b.owner[i] == color && !b.moveTargets(i).isEmpty()) {
                if (d < minGuard) minGuard = d;
            }
        }
        if (minEnemy >= 6) return 0;
        if (minGuard < minEnemy) return 0;            // 己方有子更靠近军旗，暂不告急
        return Math.min(4, 6 - minEnemy);
    }

    /** 护旗评估：明军旗沿用强惩罚；暗军旗按公开规则布防，不偷看 */
    private static double flagDefenseScore(Board b, int color, int[] sites) {
        int pressure = homePressure(b, color, sites);
        int threat = threatenedSites(b, color, sites);
        if (pressure == 0 && threat == 0) return 0;
        boolean known = visibleFlag(b, color) >= 0;
        return -pressure * 55 - threat * (known ? 400 : 260);
    }

    /** 当前行动方 color 的所有合法动作 */
    public ArrayList<Integer> legalActions(Board b, int color) {
        ArrayList<Integer> acts = new ArrayList<>();
        // 翻子：每个暗子都是一个候选
        for (int i : b.darkNodes()) acts.add(encodeFlip(i));
        // 移动：己方明子的每个落点
        for (int i = 0; i < Board.N; i++) {
            if (b.visibleOwner(i) != color) continue;
            if (!b.faceUp[i] || b.kind[i] == 0) continue;
            for (int t : b.moveTargets(i)) acts.add(encodeMove(i, t));
        }
        return acts;
    }

    /** 入口：按难度返回最佳动作 */
    public int search(int level, int color, Board board) {
        ArrayList<Integer> acts = legalActions(board, color);
        if (acts.isEmpty()) return NO_MOVE;
        if (level <= 0) return randomAction(acts, board);

        // 候选上限（难度越高看得越宽）
        int cap = level >= 4 ? 26 : (level >= 3 ? 18 : (level >= 2 ? 12 : 8));
        ArrayList<int[]> scored = scoreActions(acts, board, color, level);

        // 顶层决策：对"原路返回 / 重复动作"扣分，打破来回横跳。
        // 对手应手模拟不读 recent，避免污染。
        if (!recent.isEmpty()) {
            for (int[] sc : scored) {
                int mv = sc[0];
                if (!isFlip(mv)) {
                    double pen = repetitionPenalty(moveFrom(mv), moveTo(mv));
                    sc[1] -= (int) Math.round(pen * 100);
                }
            }
        }
        // 排序：分数降序
        scored.sort((x, y) -> Double.compare(y[1], x[1]));
        int top = Math.min(cap, scored.size());

        if (level >= 3) {
            // 1 层对手应手：对 top 候选，减去对手最佳回应收益
            int opp = Board.opposite(color);
            double best = Double.NEGATIVE_INFINITY;
            int bestMv = scored.get(0)[0];
            for (int s = 0; s < top; s++) {
                int mv = scored.get(s)[0];
                double v = scored.get(s)[1];
                if (Engine.isFlip(mv)) {
                    // 关键公平性：翻子候选不做"模拟翻子后评估"。
                    // clone 上真正翻开会揭示暗子真值，AI 据此挑翻哪个子 = 偷看，属作弊。
                    // 翻子仅用公开统计分（scoreFlip）竞争，不进入对手应手模拟。
                    if (v > best) { best = v; bestMv = mv; }
                    continue;
                }
                Board nb = board.clone();
                applyAction(nb, mv, color);
                if (nb.checkWinner() == color) { return mv; } // 直接获胜
                ArrayList<Integer> oppActs = legalActions(nb, opp);
                double oppBest = 0;
                if (!oppActs.isEmpty()) {
                    ArrayList<int[]> oppScored = scoreActions(oppActs, nb, opp, 2);
                    for (int[] os : oppScored) if (os[1] > oppBest) oppBest = os[1];
                }
                double finalV = v - 0.65 * oppBest;
                if (finalV > best) { best = finalV; bestMv = mv; }
            }
            return bestMv;
        }
        return scored.get(0)[0];
    }

    private int randomAction(ArrayList<Integer> acts, Board b) {
        // 入门：偏翻子（70%），其余随机移动
        ArrayList<Integer> flips = new ArrayList<>(), moves = new ArrayList<>();
        for (int m : acts) { if (isFlip(m)) flips.add(m); else moves.add(m); }
        if (flips.isEmpty()) return moves.get(rnd.nextInt(moves.size()));
        if (moves.isEmpty()) return flips.get(rnd.nextInt(flips.size()));
        if (rnd.nextDouble() < 0.7) return flips.get(rnd.nextInt(flips.size()));
        return moves.get(rnd.nextInt(moves.size()));
    }

    /** 给每个动作打分（从 color 视角） */
    private ArrayList<int[]> scoreActions(ArrayList<Integer> acts, Board b, int color, int level) {
        ArrayList<int[]> out = new ArrayList<>();
        int oppFlag = visibleFlag(b, Board.opposite(color));  // 敌方明军旗（可追击）
        int[] mySites = flagSites(b, color);                 // 本方军旗候选点（含暗旗）
        int pressure = homePressure(b, color, mySites);     // 老家告急程度 0..4
        for (int mv : acts) {
            double v;
            if (isFlip(mv)) {
                v = scoreFlip(b, flipNode(mv), color, level);
            } else {
                v = scoreMove(b, moveFrom(mv), moveTo(mv), color, level, oppFlag, mySites, pressure);
            }
            // 低难度加噪声
            if (level <= 2) v += (rnd.nextDouble() - 0.5) * (level == 1 ? 14 : 6);
            out.add(new int[]{mv, (int) Math.round(v * 100)});
        }
        return out;
    }

    /** 翻子打分：不读暗子真值，只按公开信息（半场归属 + 位置风险） */
    private double scoreFlip(Board b, int node, int color, int level) {
        double avgVal = 34;
        // 官方布阵：暗子归属由其所在半场决定（公开规则），翻己方半场得己方子，翻敌方半场帮对方。
        int nodeSide = (b.rowOf(node) >= 6) ? Board.RED : Board.BLUE;
        double base = (nodeSide == color ? 1.0 : -1.0) * avgVal * 0.55;
        // 早期多翻（可动子少时翻子价值高）
        int selfMovable = 0;
        for (int i = 0; i < Board.N; i++) {
            if (b.visibleOwner(i) == color && !b.moveTargets(i).isEmpty()) selfMovable++;
        }
        if (selfMovable < 3) base += 12;
        // 风险：邻近敌方明子的最大战力（翻出己方子可能被吃）
        double risk = 0;
        for (int nb : b.road[node]) {
            if (b.faceUp[nb] && b.owner[nb] != color) {
                double v = pieceValue(b.visibleKind(nb));
                if (v > risk) risk = v;
            }
        }
        base -= risk * 0.18;
        // 进攻倾向：靠近敌方底线（红在 row11，蓝在 row0）
        int targetRow = (color == Board.RED) ? 0 : 11;
        base += (1.0 - Math.abs(b.rowOf(node) - targetRow) / 11.0) * 5;
        base += (rnd.nextDouble() - 0.5) * 8;
        // 与走子评分同量级：叠加"当前局面静态评估"基准（只看明子，不偷看暗子）
        return base + evaluate(b, color) * 0.35;
    }

    /** 移动打分：克隆执行后做静态评估（暗子不变，故不偷看） */
    private double scoreMove(Board b, int from, int to, int color, int level,
                             int oppFlag, int[] mySites, int pressure) {
        int ak = b.visibleKind(from);
        int dk = b.visibleKind(to);   // 0 表示空点（暗子不会成为落点）
        int dOwn = b.visibleOwner(to);
        // 即时收益
        double gain = 0;
        if (dk == Board.FLAG) return 100000;                // 扛旗
        if (dk == 0) {
            gain = positionalGain(b, from, to, ak, color, oppFlag, mySites, pressure);
        } else if (dOwn != color) {
            if (b.isCamp(to)) return -100000;                // 行营保护（不会发生）
            double defV = pieceValue(dk);
            double atkRisk = pieceValue(ak);
            // 炸弹：同归于尽，用对方子力减自己子力
            if (ak == Board.BOMB || dk == Board.BOMB) {
                gain = defV - atkRisk;
            } else if (dk == Board.MINE) {
                gain = (ak == Board.ENG) ? defV + 12 : -atkRisk; // 工兵挖雷 / 撞雷阵亡
            } else {
                int ar = Board.KIND_RANK[ak], dr = Board.KIND_RANK[dk];
                if (ar > dr) gain = defV;
                else if (ar == dr) gain = defV - atkRisk;
                else gain = -atkRisk;
            }
            // 解危：吃掉已经能一步扛旗的敌方明子，哪怕子力略亏也值得
            if (pressure > 0 && canTakeSite(b, to, mySites)) gain += 95;
        }
        // 静态评估（含吃子后的子力差）
        Board nb = b.clone();
        ArrayList<Integer> rm = new ArrayList<>();
        int res = nb.attack(from, to, rm);
        if (res == Board.RES_ILLEGAL) return -100000;
        double eval = evaluate(nb, color);
        return gain * 1.6 + eval * 0.35;
    }

    /** 位置收益：靠近敌方底线 / 敌方明军旗、进占行营；老家告急时改为奖励回防 */
    private double positionalGain(Board b, int from, int to, int ak, int color,
                                  int oppFlag, int[] mySites, int pressure) {
        double g = 0;
        int targetRow = (color == Board.RED) ? 0 : 11;
        int d0 = Math.abs(b.rowOf(from) - targetRow);
        int d1 = Math.abs(b.rowOf(to) - targetRow);
        double advance = (d0 - d1) * 1.6;      // 向敌方底线推进
        // 大子（旅长及以上）压过前线收益减半，避免司令/军长倾巢而出、老家唱空城
        if (Board.KIND_RANK[ak] >= 6) advance *= 0.55;
        g += advance;
        if (oppFlag >= 0) {                    // 敌方军旗已暴露：主动扑向它
            int m0 = Math.abs(b.colOf(from) - b.colOf(oppFlag))
                    + Math.abs(b.rowOf(from) - b.rowOf(oppFlag));
            int m1 = Math.abs(b.colOf(to) - b.colOf(oppFlag))
                    + Math.abs(b.rowOf(to) - b.rowOf(oppFlag));
            g += (m0 - m1) * 2.4;
        }
        if (b.isCamp(to) && !b.isCamp(from)) g += 6;  // 进营安全
        if (ak == Board.ENG) g += 1.0;        // 工兵机动
        // 老家告急：靠近本方大本营 = 回防，给正分；把守家的子调走额外扣分
        if (pressure > 0) {
            int s0 = siteDist(b, from, mySites), s1 = siteDist(b, to, mySites);
            g += (s0 - s1) * (2.0 + 0.6 * pressure);
            if (s0 <= 2 && s1 > s0) g -= 8;
        }
        return g;
    }

    /** 静态局面评估（只看明子） */
    private double evaluate(Board b, int color) {
        double s = 0;
        for (int i = 0; i < Board.N; i++) {
            if (!b.faceUp[i] || b.kind[i] == 0) continue;
            double v = pieceValue(b.kind[i]);
            if (b.owner[i] == color) s += v; else s -= v;
            // 己方军旗仍在 = 巨大安全分；敌方军旗已暴露可追击
            if (b.kind[i] == Board.FLAG) {
                if (b.owner[i] == color) s += 300; else s -= 300;
            }
            // 行营内的己方子加分
            if (b.owner[i] == color && b.isCamp(i)) s += 4;
        }
        // 护旗：明军旗与暗军旗统一评估（暗旗按「必在大本营」这一公开规则布防，不偷看）
        s += flagDefenseScore(b, color, flagSites(b, color));
        // 机动性
        int myMob = 0;
        for (int i = 0; i < Board.N; i++) {
            if (b.visibleOwner(i) == color && !b.moveTargets(i).isEmpty()) myMob++;
        }
        s += myMob * 1.2;
        return s;
    }

    /** 在棋谱重放 / 搜索中应用一个动作（不产生动画） */
    public static int applyAction(Board b, int mv, int color) {
        if (mv == NO_MOVE) return Board.RES_ILLEGAL;
        if (isFlip(mv)) {
            int k = b.flip(flipNode(mv));
            return k == 0 ? Board.RES_ILLEGAL : Board.RES_WIN;
        }
        int from = moveFrom(mv), to = moveTo(mv);
        return b.attack(from, to, null);
    }
}
