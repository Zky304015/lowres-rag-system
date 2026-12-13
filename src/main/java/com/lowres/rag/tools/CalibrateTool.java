package com.lowres.rag.tools;

import java.io.File;
import java.io.IOException;

/**
 * 命令行入口：阈值校准并出曲线（成员2）
 * 内部委托给 Python 脚本 p2_tools/calibrate.py。
 */
public class CalibrateTool {

    public static void main(String[] args) throws IOException, InterruptedException {
        System.out.println("[CalibrateTool] 调用 Python calibrate.py 生成阈值表 + 曲线 ...");
        String py = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? ".\\p2env\\Scripts\\python.exe" : "p2env/bin/python";

        if (!new File("p2_tools/calibrate.py").exists()) {
            System.err.println("找不到 p2_tools/calibrate.py");
            System.exit(1);
        }

        String[] cmd = new String[args.length + 2];
        cmd[0] = py;
        cmd[1] = "p2_tools/calibrate.py";
        System.arraycopy(args, 0, cmd, 2, args.length);

        Process p = Runtime.getRuntime().exec(cmd);
        byte[] buf = new byte[4096];
        int n;
        while ((n = p.getInputStream().read(buf)) > 0) System.out.write(buf, 0, n);
        while ((n = p.getErrorStream().read(buf)) > 0) System.err.write(buf, 0, n);
        int rc = p.waitFor();
        System.out.println("[CalibrateTool] rc=" + rc);
        System.exit(rc);
    }
}
