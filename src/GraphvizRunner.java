import java.io.File;
import java.io.IOException;

public class GraphvizRunner {
    // 调用dot.exe执行布局
    public static void layout(String dotExePath, File inputDot, File outputDot) throws IOException, InterruptedException {
        File dotExe = new File(dotExePath);
        if (!dotExe.exists()) {
            throw new IOException("错误: Graphviz的dot.exe不存在 - " + dotExePath);
        }

        // 构建命令行
        ProcessBuilder pb = new ProcessBuilder(
                dotExe.getAbsolutePath(),
                "-Tdot",
                inputDot.getAbsolutePath(),
                "-o",
                outputDot.getAbsolutePath()
        );
        pb.inheritIO(); // 继承控制台输出，方便调试

        // 执行命令
        Process process = pb.start();
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new RuntimeException("错误: Graphviz执行失败，退出码: " + exitCode);
        }
    }
}