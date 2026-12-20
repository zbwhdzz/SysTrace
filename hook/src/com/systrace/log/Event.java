package com.systrace.log;

/** 一条待落盘的审计事件（在 hook 线程只做对象创建，格式化交给写盘线程） */
final class Event {
    final long ts;
    final int pid;
    final int uid;
    final String cat;
    final String act;
    final String target;
    final String detail;

    Event(long ts, int pid, int uid, String cat, String act, String target, String detail) {
        this.ts = ts;
        this.pid = pid;
        this.uid = uid;
        this.cat = cat;
        this.act = act;
        this.target = target;
        this.detail = detail;
    }
}
