package com.lowres.rag.tools;

import java.io.File;
import java.io.IOException;

/**
 * 命令行入口：按 D1 四类口径造负样本（成员2）
 * 内部委托给 Python 脚本 p2_tools/hardneg.py；若不可用则提示手动运行。
 */
public class HardNegTool {

    public static void main(String[] args) throws IOException, InterruptedException {
        System.out.println("[HardNegTool] 调用 Python hardneg.py 生成负样本 ...");
        String py = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? ".\\p2env\\Scripts\\python.exe" : "p2env/bin/python";

        if (!new File("p2_tools/hardneg.py").exists()) {
            System.err.println("找不到 p2_tools/hardneg.py");
            System.exit(1);
        }

        String[] cmd = new String[args.length + 2];
        cmd[0] = py;
        cmd[1] = "p2_tools/hardneg.py";
        System.arraycopy(args, 0, cmd, 2, args.length);

        Process p = Runtime.getRuntime().exec(cmd);
        byte[] buf = new byte[4096];
        int n;
        while ((n = p.getInputStream().read(buf)) > 0) System.out.write(buf, 0, n);
        while ((n = p.getErrorStream().read(buf)) > 0) System.err.write(buf, 0, n);
        int rc = p.waitFor();
        System.out.println("[HardNegTool] rc=" + rc);
        System.exit(rc);
    }
}
