package com.xiaojw.dpadavc;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * 常驻 root shell。
 *
 * <p>为什么需要它：底包（Di3.0 2511）的小迪 TTS 只能靠 {@code am broadcast} 以 root 身份发
 * （接收器要求 signature|privileged 权限，uid 0 在 checkComponentPermission 里直接放行）。
 * 原先每次播报都 {@code Runtime.exec(new String[]{"su","-c",cmd})} —— 一次 fork 两个进程
 * （su + app_process），实测在车机这种 SoC 上 150~400ms CPU，绑到按键上连按时开销就上来了。
 *
 * <p>这里改成一个常驻的 {@code su -c sh}：每条命令只是往它的 stdin 写一行，
 * 省掉 su 的启动与鉴权；输出由单独的排水线程读掉，防止管道写满把 su 卡死。
 *
 * <p>线程安全：{@link #run(String)} 串行执行。失败（su 不可用 / 进程已死）会自动降级成
 * 一次性 exec，并在 5 秒内不重试常驻壳，避免反复失败拖慢系统。
 */
final class RootShell {

    private static Process proc;
    private static OutputStream stdin;
    private static volatile boolean dead = true;
    private static long lastSpawnFailAt;
    /** 常驻壳不可用时，多久内不再尝试（毫秒） */
    private static final long SPAWN_RETRY_MS = 5000;

    private RootShell() {
    }

    /** 有没有可用的 root（粗判：启动过常驻壳或一次性 exec 成功过） */
    static boolean available() {
        return !dead || proc != null;
    }

    /**
     * 在 root 下执行一条 shell 命令（不等待结果）。
     *
     * @return true 表示命令已交给 shell；false 表示 su 不可用（调用方自行降级）
     */
    static synchronized boolean run(String cmd) {
        if (cmd == null || cmd.length() == 0) {
            return false;
        }
        if (ensure()) {
            try {
                stdin.write((cmd + "\n").getBytes("UTF-8"));
                stdin.flush();
                return true;
            } catch (Throwable t) {
                DpadAvcService.logStatic("RootShell 写入失败，重置: " + t);
                close();
            }
        }
        // 常驻壳起不来：退回一次性 exec（至少别丢功能）
        try {
            Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            return true;
        } catch (Throwable t) {
            DpadAvcService.logStatic("RootShell 一次性 exec 也失败: " + t);
            return false;
        }
    }

    /** 启动/复用常驻壳；失败返回 false（并做冷却） */
    private static boolean ensure() {
        if (proc != null && !dead) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - lastSpawnFailAt < SPAWN_RETRY_MS) {
            return false;
        }
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "sh"});
            final InputStream in = p.getInputStream();
            final InputStream err = p.getErrorStream();
            drain(in);
            drain(err);
            proc = p;
            stdin = p.getOutputStream();
            dead = false;
            DpadAvcService.logStatic("RootShell 常驻壳已启动");
            return true;
        } catch (Throwable t) {
            lastSpawnFailAt = now;
            dead = true;
            DpadAvcService.logStatic("RootShell 启动失败: " + t);
            return false;
        }
    }

    /** 排水线程：读掉 stdout/stderr，避免管道满导致 su 阻塞 */
    private static void drain(final InputStream in) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buf = new byte[512];
                try {
                    while (in.read(buf) > 0) {
                        // 丢掉输出；需要细节看日志文件
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "rootshell-drain");
        t.setDaemon(true);
        t.start();
    }

    private static void close() {
        dead = true;
        try {
            if (stdin != null) {
                stdin.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (proc != null) {
                proc.destroy();
            }
        } catch (Throwable ignored) {
        }
        stdin = null;
        proc = null;
    }
}
