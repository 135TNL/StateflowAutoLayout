import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public class SlxProcessor {
    // Graphviz的dot.exe路径（根据实际目录调整）
    private static final String DOT_EXE_PATH = "Graphviz/bin/dot.exe";

    public void process(File slxFile) throws Exception {
        // 1. 初始化工作目录
        File workDir = new File("work");
        if (!workDir.exists()) workDir.mkdirs();
        cleanOldFiles(workDir); // 清理旧文件

        // 2. 复制SLX文件并重命名为ZIP（避免文件占用）
        String baseName = slxFile.getName().replace(".slx", "");
        File zipFile = new File(workDir, baseName + ".zip");
        System.out.println("Step1: 复制SLX文件到 -> " + zipFile.getAbsolutePath());
        if (zipFile.exists()) zipFile.delete();
        Files.copy(slxFile.toPath(), zipFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

        // 3. 解压ZIP文件
        File unzipDir = new File(workDir, "unzip");
        if (unzipDir.exists()) deleteDirectory(unzipDir); // 删除旧解压目录
        System.out.println("Step2: 解压ZIP文件到 -> " + unzipDir.getAbsolutePath());
        ZipUtils.unzip(zipFile, unzipDir);

        // 4. 查找simulink/stateflow下chart开头的XML文件
        File stateflowDir = new File(unzipDir, "simulink/stateflow");
        if (!stateflowDir.exists()) {
            throw new RuntimeException("错误: 未找到simulink/stateflow目录 - " + stateflowDir);
        }
        File chartXml = findChartXml(stateflowDir);
        if (chartXml == null) {
            throw new RuntimeException("错误: 在stateflow目录下未找到chart开头的XML文件");
        }
        System.out.println("Step3: 找到目标XML文件 -> " + chartXml.getAbsolutePath());

        // 5. 生成DOT文件（调用你提供的StateflowXmlToDot）
        File dotFile = new File(workDir, "model.dot");
        System.out.println("Step4: 转换XML到DOT -> " + dotFile.getAbsolutePath());
        StateflowXmlToDot.main(new String[]{chartXml.getAbsolutePath(), dotFile.getAbsolutePath()});

        // 6. 调用Graphviz生成布局后的DOT文件
        File layoutDotFile = new File(workDir, "model_layout.dot");
        System.out.println("Step5: 执行Graphviz布局 -> " + layoutDotFile.getAbsolutePath());
        GraphvizRunner.layout(DOT_EXE_PATH, dotFile, layoutDotFile);

        // 7. 将布局写回XML文件
        System.out.println("Step6: 将布局写回XML -> " + chartXml.getAbsolutePath());
        DotToXml.applyLayout(layoutDotFile, chartXml);

        // 8. 重新打包为ZIP（保持原目录结构）
        File newZipFile = new File(workDir, "result.zip");
        if (newZipFile.exists()) newZipFile.delete();
        System.out.println("Step7: 重新打包目录为ZIP -> " + newZipFile.getAbsolutePath());
        ZipUtils.zipDirectory(unzipDir, newZipFile);

        // 9. 将ZIP重命名为SLX
        File newSlxFile = new File(workDir, "result.slx");
        if (newSlxFile.exists()) newSlxFile.delete();
        newZipFile.renameTo(newSlxFile);
        System.out.println("Step8: 重命名为SLX文件 -> " + newSlxFile.getAbsolutePath());
    }

    // 查找chart开头的XML文件
    private File findChartXml(File stateflowDir) {
        File[] files = stateflowDir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.isFile() && f.getName().startsWith("chart") && f.getName().endsWith(".xml")) {
                return f;
            }
        }
        return null;
    }

    // 清理work目录下的旧结果文件
    private void cleanOldFiles(File workDir) {
        File[] files = workDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().equals("result.zip") || f.getName().equals("result.slx") ||
                f.getName().equals("model.dot") || f.getName().equals("model_layout.dot")) {
                f.delete();
            }
        }
    }

    // 删除目录及所有内容
    private void deleteDirectory(File dir) throws IOException {
        if (!dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    deleteDirectory(f);
                } else {
                    if (!f.delete()) {
                        throw new IOException("无法删除文件: " + f.getAbsolutePath());
                    }
                }
            }
        }
        if (!dir.delete()) {
            throw new IOException("无法删除目录: " + dir.getAbsolutePath());
        }
    }
}