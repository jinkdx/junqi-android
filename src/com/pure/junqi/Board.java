package com.pure.junqi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;

/**
 * 军棋（陆战棋）规则内核。纯 Java，无 Android 依赖，便于 JVM 单元测试。
 *
 * 棋盘：标准 12 行 × 5 列 = 60 个交叉点。
 *   row 0..5   蓝方阵地（row0 为蓝方底线）
 *   row 6..11  红方阵地（row11 为红方底线）
 *   row5 / row6 之间为前线，仅 col 0/2/4 三处公路通道相连。
 * 节点类型：STOP(兵站) / CAMP(行营，10 个，安全区) / HQ(大本营，4 个)。
 *   - 非行营节点共 50 个（46 兵站 + 4 大本营），正好摆 50 枚棋子（每方 25）。
 *   - 行营初始留空，只能被移动进入；行营内的棋子不可被攻击。
 * 线路：
 *   - 公路：正交相邻一步；行营额外带对角斜线（起点或终点为行营时允许对角）。
 *   - 铁路：col 0 / col 4 两条纵向贯通 12 行；row 1 / 5 / 6 / 10 四条横向贯通 5 列。
 *     普通棋子沿铁路只能直线走（不可拐弯、不可越子），工兵可沿铁路网任意拐弯。
 * 玩法（两者均遵守官方布阵约束）：
 *   - 双方各 25 子布于己方半场的 25 个非行营节点：军旗入本方大本营、3 枚地雷限本方
 *     最后两行、2 枚炸弹不放本方第一排、10 个行营不布子。
 *   - 翻棋（MODE_DARK）：全部背面朝上暗置，逐手翻开；阵营按半场固定（红下半 / 蓝上半）。
 *   - 明棋（MODE_OPEN）：全部正面朝上公开，无翻子阶段。
 * 吃子：司令>军长>师长>旅长>团长>营长>连长>排长>工兵；同级同归于尽；
 *   炸弹与任何子同归于尽；地雷不可动，工兵可挖、其余子碰雷阵亡；军旗被扛即负。
 * 行棋：公路一步；铁路直线不拐弯（工兵除外）；行营为安全区且营内棋子只走一步；
 *   大本营内的棋子不能再移动。
 */
public final class Board {

    // 阵营
    public static final int EMPTY = 0;
    public static final int RED = 1;
    public static final int BLUE = 2;

    // 节点类型
    public static final int STOP = 0;
    public static final int CAMP = 1;
    public static final int HQ = 2;

    // 棋子种类
    public static final int CMD = 1;   // 司令
    public static final int GEN = 2;   // 军长
    public static final int DIV = 3;   // 师长
    public static final int BRG = 4;   // 旅长
    public static final int REG = 5;   // 团长
    public static final int BAT = 6;   // 营长
    public static final int COM = 7;   // 连长
    public static final int PLA = 8;   // 排长
    public static final int ENG = 9;   // 工兵
    public static final int MINE = 10; // 地雷
    public static final int BOMB = 11; // 炸弹
    public static final int FLAG = 12; // 军旗

    public static final String[] KIND_NAME = {
            "", "司令", "军长", "师长", "旅长", "团长", "营长",
            "连长", "排长", "工兵", "地雷", "炸弹", "军旗"
    };
    /** 战斗力等级，越高越强；地雷/炸弹/军旗为特殊（0） */
    public static final int[] KIND_RANK = {0, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 0, 0};
    /** 每方各兵种数量，合计 25 */
    public static final int[] KIND_COUNT = {0, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 2, 1};

    public static final int COLS = 5;
    public static final int ROWS = 12;
    public static final int N = COLS * ROWS;

    public static final int MODE_DARK = 0;  // 翻棋（暗棋）
    public static final int MODE_OPEN = 1;  // 明棋（全公开）

    // 战斗结果码
    public static final int RES_ILLEGAL = -99;
    public static final int RES_LOSE = -1;   // 攻方阵亡，守方留原地
    public static final int RES_BOTH = 0;    // 同归于尽
    public static final int RES_WIN = 1;     // 守方被吃，攻方进占
    public static final int RES_FLAG = 2;    // 扛军旗，对局结束

    // UI 提示用的「预测结果码」：只描述攻防优劣，不参与规则判定
    public static final int OUT_MOVE = 3;   // 单纯移动 / 无风险
    public static final int OUT_FLAG = 2;   // 扛军旗（必胜）
    public static final int OUT_WIN = 1;    // 攻方吃掉守方
    public static final int OUT_BOTH = 0;   // 同归于尽
    public static final int OUT_LOSE = -1;  // 攻方阵亡

    // 局面数据
    public int[] kind;      // 0 空 / 1..12 兵种
    public int[] owner;     // 0 / RED / BLUE
    public boolean[] faceUp;// 是否已翻开（明子）
    public int[] nodeType;  // 静态：STOP / CAMP / HQ
    public int turn = RED;  // 当前行动方
    public int winner = 0;  // 0 未结束 / RED / BLUE
    public int mode = MODE_DARK;
    public long seed = 0;

    // 拓扑（静态，构造一次）
    public int[][] road;       // 公路一步邻接
    public int[][] rail;       // 铁路图一步邻接（工兵用）
    public int[][] railLines;  // 每条铁路线的节点序列（直线，普通棋子用）

    public Board() {
        buildTopology();
        kind = new int[N];
        owner = new int[N];
        faceUp = new boolean[N];
        setup(0L, MODE_DARK);
    }

    public int idx(int col, int row) { return row * COLS + col; }
    public int colOf(int i) { return i % COLS; }
    public int rowOf(int i) { return i / COLS; }
    public boolean onBoard(int c, int r) { return c >= 0 && c < COLS && r >= 0 && r < ROWS; }
    public static int opposite(int c) { return c == RED ? BLUE : RED; }

    // ---------------- 拓扑构造 ----------------

    private void buildTopology() {
        nodeType = new int[N];
        // 大本营：蓝 (0,1)(0,3)；红 (11,1)(11,3)
        nodeType[idx(1, 0)] = HQ;  nodeType[idx(3, 0)] = HQ;
        nodeType[idx(1, 11)] = HQ; nodeType[idx(3, 11)] = HQ;
        // 行营：蓝 (2,1)(2,3)(3,2)(4,1)(4,3)；红镜像 (9,1)(9,3)(8,2)(7,1)(7,3)
        int[][] camps = {
                {1, 2}, {3, 2}, {2, 3}, {1, 4}, {3, 4},
                {1, 9}, {3, 9}, {2, 8}, {1, 7}, {3, 7}
        };
        for (int[] c : camps) nodeType[idx(c[0], c[1])] = CAMP;

        @SuppressWarnings("unchecked")
        ArrayList<Integer>[] roadTmp = new ArrayList[N];
        for (int i = 0; i < N; i++) roadTmp[i] = new ArrayList<>();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                int i = idx(c, r);
                // 正交相邻
                int[][] orth = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] d : orth) {
                    int nc = c + d[0], nr = r + d[1];
                    if (!onBoard(nc, nr)) continue;
                    // 前线：row5 与 row6 之间仅 col 0/2/4 连通
                    if ((r == 5 && nr == 6) || (r == 6 && nr == 5)) {
                        if (c != 0 && c != 2 && c != 4) continue;
                    }
                    roadTmp[i].add(idx(nc, nr));
                }
                // 行营斜线：起点或终点为行营时允许对角一步
                int[][] diag = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
                for (int[] d : diag) {
                    int nc = c + d[0], nr = r + d[1];
                    if (!onBoard(nc, nr)) continue;
                    int j = idx(nc, nr);
                    if (nodeType[i] == CAMP || nodeType[j] == CAMP) {
                        if (!roadTmp[i].contains(j)) roadTmp[i].add(j);
                    }
                }
            }
        }
        road = new int[N][];
        for (int i = 0; i < N; i++) {
            road[i] = new int[roadTmp[i].size()];
            for (int k = 0; k < roadTmp[i].size(); k++) road[i][k] = roadTmp[i].get(k);
        }

        // 铁路线：2 条纵线（col 0/4 全 12 行）+ 4 条横线（row 1/5/6/10 全 5 列）
        ArrayList<int[]> lines = new ArrayList<>();
        for (int c : new int[]{0, 4}) {
            int[] ln = new int[ROWS];
            for (int r = 0; r < ROWS; r++) ln[r] = idx(c, r);
            lines.add(ln);
        }
        for (int r : new int[]{1, 5, 6, 10}) {
            int[] ln = new int[COLS];
            for (int c = 0; c < COLS; c++) ln[c] = idx(c, r);
            lines.add(ln);
        }
        railLines = lines.toArray(new int[0][]);

        @SuppressWarnings("unchecked")
        ArrayList<Integer>[] railTmp = new ArrayList[N];
        for (int i = 0; i < N; i++) railTmp[i] = new ArrayList<>();
        for (int[] ln : railLines) {
            for (int k = 0; k + 1 < ln.length; k++) {
                int a = ln[k], b = ln[k + 1];
                if (!railTmp[a].contains(b)) railTmp[a].add(b);
                if (!railTmp[b].contains(a)) railTmp[b].add(a);
            }
        }
        rail = new int[N][];
        for (int i = 0; i < N; i++) {
            rail[i] = new int[railTmp[i].size()];
            for (int k = 0; k < railTmp[i].size(); k++) rail[i][k] = railTmp[i].get(k);
        }
    }

    public boolean isCamp(int i) { return nodeType[i] == CAMP; }
    public boolean isHQ(int i) { return nodeType[i] == HQ; }
    /** 该点是否不可放置棋子（行营） */
    public boolean isNoPlace(int i) { return nodeType[i] == CAMP; }

    // ---------------- 开局布置 ----------------

    public void setup(long sd, int md) {
        this.seed = sd;
        this.mode = md;
        Arrays.fill(kind, 0);
        Arrays.fill(owner, 0);
        Arrays.fill(faceUp, false);
        turn = RED;
        winner = 0;
        Random rnd = new Random(sd);

        // 官方标准布阵：双方各 25 子布于己方半场 25 个非行营节点。
        // 翻棋=全部暗置（逐手翻开）；明棋=全部公开。两者布阵约束完全一致。
        ArrayList<Integer> redNodes = new ArrayList<>(), blueNodes = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            if (isNoPlace(i)) continue;               // 行营不布子
            if (rowOf(i) >= 6) redNodes.add(i); else blueNodes.add(i);
        }
        boolean up = (md == MODE_OPEN);
        placeArmy(blueNodes, BLUE, rnd, up);
        placeArmy(redNodes, RED, rnd, up);
    }

    /**
     * 官方布阵约束（各流派通用底线）：
     *   ① 军旗只能放在本方大本营（两个大本营任选其一）；
     *   ② 3 枚地雷只能放在本方最后两行；
     *   ③ 2 枚炸弹不能放在本方第一排（最靠近前线的一排）；
     *   ④ 行营不布子（调用方已排除）。
     * 另一个大本营固定放 1 枚地雷——大本营内棋子按官方规则不可移动，
     * 这样可以避免把可动的大子"锁死"在大本营里。
     */
    private void placeArmy(ArrayList<Integer> nodes, int color, Random rnd, boolean faceUp) {
        int bottomRow = (color == RED) ? 11 : 0;   // 底线（大本营行）
        int secondRow = (color == RED) ? 10 : 1;   // 倒数第二行
        int frontRow  = (color == RED) ? 6 : 5;    // 第一排（靠前线）

        // 本方两个大本营
        ArrayList<Integer> hqs = new ArrayList<>();
        for (int p : nodes) if (isHQ(p) && rowOf(p) == bottomRow) hqs.add(p);
        shuffle(hqs, rnd);

        ArrayList<Integer> slots = new ArrayList<>(nodes);
        shuffle(slots, rnd);

        // ① 军旗入大本营
        int flagSlot = hqs.isEmpty() ? slots.get(0) : hqs.get(0);
        setPiece(flagSlot, FLAG, color, faceUp);
        slots.remove(Integer.valueOf(flagSlot));

        // ② 地雷 3 枚：另一大本营 1 枚 + 最后两行兵站 2 枚
        int mines = 0;
        if (hqs.size() > 1) {
            int other = hqs.get(1);
            setPiece(other, MINE, color, faceUp);
            slots.remove(Integer.valueOf(other));
            mines++;
        }
        ArrayList<Integer> minePool = new ArrayList<>();
        for (int p : slots) {
            int r = rowOf(p);
            if (r == bottomRow || r == secondRow) minePool.add(p);
        }
        shuffle(minePool, rnd);
        for (int i = 0; i < minePool.size() && mines < KIND_COUNT[MINE]; i++) {
            int p = minePool.get(i);
            setPiece(p, MINE, color, faceUp);
            slots.remove(Integer.valueOf(p));
            mines++;
        }
        while (mines < KIND_COUNT[MINE] && !slots.isEmpty()) {   // 兜底（理论不触发）
            int p = slots.remove(0);
            setPiece(p, MINE, color, faceUp);
            mines++;
        }

        // ③ 炸弹 2 枚：不放第一排
        ArrayList<Integer> bombPool = new ArrayList<>();
        for (int p : slots) if (rowOf(p) != frontRow) bombPool.add(p);
        shuffle(bombPool, rnd);
        int bombs = 0;
        for (int i = 0; i < bombPool.size() && bombs < KIND_COUNT[BOMB]; i++) {
            int p = bombPool.get(i);
            setPiece(p, BOMB, color, faceUp);
            slots.remove(Integer.valueOf(p));
            bombs++;
        }
        while (bombs < KIND_COUNT[BOMB] && !slots.isEmpty()) {    // 兜底（理论不触发）
            int p = slots.remove(0);
            setPiece(p, BOMB, color, faceUp);
            bombs++;
        }

        // ④ 其余 19 枚（司令…工兵）随机填入剩余节点
        ArrayList<Integer> rest = new ArrayList<>();
        for (int k = 1; k < KIND_COUNT.length; k++) {
            if (k == FLAG || k == MINE || k == BOMB) continue;
            for (int n = 0; n < KIND_COUNT[k]; n++) rest.add(k);
        }
        shuffle(rest, rnd);
        for (int i = 0; i < slots.size() && i < rest.size(); i++) {
            setPiece(slots.get(i), rest.get(i), color, faceUp);
        }
    }

    /** 直接摆放 / 清除一枚棋子（供棋谱导入重放与局面构造使用；p 为节点 index） */
    public void placeAt(int p, int k, int c, boolean up) {
        kind[p] = k; owner[p] = c; faceUp[p] = up;
    }

    private void setPiece(int p, int k, int c, boolean up) {
        placeAt(p, k, c, up);
    }

    private static <T> void shuffle(ArrayList<T> a, Random rnd) {
        for (int i = a.size() - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            T t = a.get(i); a.set(i, a.get(j)); a.set(j, t);
        }
    }

    // ---------------- 可见性（AI 只用这些接口，绝不偷看暗子） ----------------

    /** 暗子返回 0（未知），明子返回真实兵种 */
    public int visibleKind(int i) { return faceUp[i] ? kind[i] : 0; }
    /** 暗子返回 0（未知），明子返回真实阵营 */
    public int visibleOwner(int i) { return faceUp[i] ? owner[i] : 0; }
    public boolean isDark(int i) { return kind[i] != 0 && !faceUp[i]; }
    public boolean isEmpty(int i) { return kind[i] == 0; }

    // ---------------- 落点合法性 ----------------

    /** from 处的己方明子能否落到 to（含攻击） */
    private boolean canLand(int from, int to) {
        if (kind[to] == 0) return true;              // 空点
        if (!faceUp[to]) return false;               // 暗子：只能翻，不能碰
        if (owner[to] == owner[from]) return false;  // 己方子
        if (isCamp(to)) return false;                // 行营保护
        return true;                                 // 敌方明子（非行营）：可攻击
    }

    private boolean movable(int i) {
        if (kind[i] == 0 || !faceUp[i]) return false;
        int k = kind[i];
        if (k == MINE || k == FLAG) return false;  // 地雷、军旗不可移动
        if (isHQ(i)) return false;                  // 官方：进入大本营的棋子不能再移动
        return true;
    }

    /** 返回 from 处棋子一步可达的所有节点（空点或可攻击的敌方明子） */
    public ArrayList<Integer> moveTargets(int from) {
        ArrayList<Integer> res = new ArrayList<>();
        if (!movable(from)) return res;
        int k = kind[from];

        // 公路一步
        for (int nb : road[from]) {
            if (canLand(from, nb)) res.add(nb);
        }

        // 官方：行营里的棋子每次只能移动一步（公路，含对角斜线），不得沿铁路长驱
        if (isCamp(from)) {
            ArrayList<Integer> oneStep = new ArrayList<>();
            boolean[] mk = new boolean[N];
            for (int v : res) if (!mk[v]) { mk[v] = true; oneStep.add(v); }
            return oneStep;
        }

        if (k == ENG) {
            // 工兵：沿铁路网 BFS，可拐弯；只经过空点，遇敌方明子可作为攻击终点
            boolean[] seen = new boolean[N];
            ArrayList<Integer> queue = new ArrayList<>();
            queue.add(from); seen[from] = true;
            int head = 0;
            while (head < queue.size()) {
                int cur = queue.get(head++);
                for (int nb : rail[cur]) {
                    if (seen[nb]) continue;
                    seen[nb] = true;
                    if (kind[nb] == 0) {
                        res.add(nb);              // 可停的空点
                        queue.add(nb);            // 继续沿铁路扩展
                    } else if (faceUp[nb] && owner[nb] != owner[from] && !isCamp(nb)) {
                        res.add(nb);              // 撞击敌方明子
                    }
                    // 暗子 / 己方子 / 行营内的敌子：不可进入，也不扩展
                }
            }
        } else {
            // 普通棋子：沿所在铁路线直线走，不拐弯、不越子
            for (int[] ln : railLines) {
                int pos = -1;
                for (int t = 0; t < ln.length; t++) if (ln[t] == from) { pos = t; break; }
                if (pos < 0) continue;
                // 两个方向
                for (int dir : new int[]{-1, 1}) {
                    for (int t = pos + dir; t >= 0 && t < ln.length; t += dir) {
                        int nb = ln[t];
                        if (kind[nb] == 0) {
                            res.add(nb);          // 空点可停
                        } else {
                            if (canLand(from, nb)) res.add(nb); // 敌方明子可攻击
                            break;                // 遇子即停（不可越子）
                        }
                    }
                }
            }
        }
        // 去重
        ArrayList<Integer> uniq = new ArrayList<>();
        boolean[] mark = new boolean[N];
        for (int v : res) if (!mark[v]) { mark[v] = true; uniq.add(v); }
        return uniq;
    }

    /**
     * 预测 from→to 的攻防结果，绝不修改局面。
     * 仅供 UI 把「能打赢」与「会送子」分色标识、以及落子前二次确认使用；
     * 判定逻辑与 attack() 保持一致，但只读，不产生任何副作用。
     * 暗子、己方子、行营等非法落点统一返回 OUT_MOVE（它们不会出现在 moveTargets 里）。
     */
    public int predictOutcome(int from, int to) {
        if (kind[from] == 0 || !faceUp[from]) return OUT_MOVE;
        if (kind[from] == MINE || kind[from] == FLAG || isHQ(from)) return OUT_MOVE;
        if (kind[to] == 0 || !faceUp[to]) return OUT_MOVE;
        if (owner[to] == owner[from] || isCamp(to)) return OUT_MOVE;
        int ak = kind[from], dk = kind[to];
        if (dk == FLAG) return OUT_FLAG;
        if (ak == BOMB || dk == BOMB) return OUT_BOTH;
        if (dk == MINE) return (ak == ENG) ? OUT_WIN : OUT_LOSE;
        int ar = KIND_RANK[ak], dr = KIND_RANK[dk];
        if (ar > dr) return OUT_WIN;
        if (ar == dr) return OUT_BOTH;
        return OUT_LOSE;
    }

    // ---------------- 动作 ----------------

    /** 翻开暗子，返回翻出的兵种（非法返回 0） */
    public int flip(int i) {
        if (kind[i] == 0 || faceUp[i]) return 0;
        faceUp[i] = true;
        return kind[i];
    }

    public ArrayList<Integer> darkNodes() {
        ArrayList<Integer> a = new ArrayList<>();
        for (int i = 0; i < N; i++) if (isDark(i)) a.add(i);
        return a;
    }

    /**
     * 执行 from → to 的战斗 / 移动。removedOut 收集被移除的节点（供动画）。
     * 返回结果码 RES_*。调用前请确保 to ∈ moveTargets(from)。
     */
    public int attack(int from, int to, ArrayList<Integer> removedOut) {
        if (removedOut != null) removedOut.clear();
        if (!movable(from)) return RES_ILLEGAL;
        if (!canLand(from, to)) return RES_ILLEGAL;
        // 路径连通性校验：防止棋谱注入或调用方 bug 造成"瞬移"（to 必须是合法落点）
        if (!moveTargets(from).contains(to)) return RES_ILLEGAL;

        int ak = kind[from], dk = kind[to];
        int ao = owner[from];

        if (kind[to] == 0) {
            // 单纯移动
            setPiece(to, ak, ao, true);
            clear(from);
            return RES_WIN;
        }

        // 扛军旗
        if (dk == FLAG) {
            clear(to);
            setPiece(to, ak, ao, true);
            clear(from);
            winner = ao;
            return RES_FLAG;
        }
        // 炸弹：与任何子同归于尽
        if (ak == BOMB || dk == BOMB) {
            if (removedOut != null) { removedOut.add(from); removedOut.add(to); }
            clear(from); clear(to);
            return RES_BOTH;
        }
        // 地雷（守方）
        if (dk == MINE) {
            if (ak == ENG) {
                // 工兵挖雷
                if (removedOut != null) removedOut.add(to);
                clear(to);
                setPiece(to, ak, ao, true);
                clear(from);
                return RES_WIN;
            } else {
                // 攻方阵亡，地雷留原地
                if (removedOut != null) removedOut.add(from);
                clear(from);
                return RES_LOSE;
            }
        }
        // 普通级别比较
        int ar = KIND_RANK[ak], dr = KIND_RANK[dk];
        if (ar > dr) {
            if (removedOut != null) removedOut.add(to);
            clear(to);
            setPiece(to, ak, ao, true);
            clear(from);
            return RES_WIN;
        } else if (ar == dr) {
            if (removedOut != null) { removedOut.add(from); removedOut.add(to); }
            clear(from); clear(to);
            return RES_BOTH;
        } else {
            if (removedOut != null) removedOut.add(from);
            clear(from);
            return RES_LOSE;
        }
    }

    private void clear(int i) { kind[i] = 0; owner[i] = 0; faceUp[i] = false; }

    // ---------------- 胜负 ----------------

    private boolean hasFlag(int color) {
        for (int i = 0; i < N; i++) if (kind[i] == FLAG && owner[i] == color) return true;
        return false;
    }

    /** 该方是否还有任何行动（有暗子可翻 或 有己方明子可动） */
    public boolean hasAnyAction(int color) {
        if (!darkNodes().isEmpty()) return true;  // 暗子对双方都可翻
        for (int i = 0; i < N; i++) {
            if (kind[i] != 0 && faceUp[i] && owner[i] == color && !moveTargets(i).isEmpty()) return true;
        }
        return false;
    }

    private boolean hasAnyPiece(int color) {
        for (int i = 0; i < N; i++) if (kind[i] != 0 && owner[i] == color) return true;
        return false;
    }

    /** 更新并返回 winner（0 / RED / BLUE） */
    public int checkWinner() {
        if (winner != 0) return winner;
        if (!hasFlag(BLUE)) { winner = RED; return winner; }
        if (!hasFlag(RED)) { winner = BLUE; return winner; }
        if (!darkNodes().isEmpty()) return 0;   // 还有暗子，双方仍有翻子动作
        if (!hasAnyPiece(BLUE)) { winner = RED; return winner; }
        if (!hasAnyPiece(RED)) { winner = BLUE; return winner; }
        if (!hasAnyAction(BLUE)) { winner = RED; return winner; }
        if (!hasAnyAction(RED)) { winner = BLUE; return winner; }
        return 0;
    }

    // ---------------- 快照 ----------------

    public Board clone() {
        Board b = new Board();
        b.copyFrom(this);
        return b;
    }

    public void copyFrom(Board o) {
        System.arraycopy(o.kind, 0, kind, 0, N);
        System.arraycopy(o.owner, 0, owner, 0, N);
        System.arraycopy(o.faceUp, 0, faceUp, 0, N);
        turn = o.turn; winner = o.winner; mode = o.mode; seed = o.seed;
    }
}
