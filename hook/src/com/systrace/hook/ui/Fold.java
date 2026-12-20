package com.systrace.hook.ui;

import java.util.ArrayList;
import java.util.List;

/** 折叠后的一簇：同一个 类别+动作+目标 连续出现多次（从 MainActivity 拆出） */
final class Fold {
    final List<Row> rows = new ArrayList<>();
    Row top() { return rows.get(0); }
    int n() { return rows.size(); }
}
