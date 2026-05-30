import java.io.File;

public class Main {
    public static void main(String[] args) throws Exception {
        // 校验命令行参数
        if (args.length != 1) {
            System.out.println("使用方法:");
            System.out.println("java -cp src Main <SLX文件完整路径>");
            System.out.println("示例: java -cp src Main D:/srtp/ex1.slx");
            return;
        }

        String slxPath = args[0];
        File slxFile = new File(slxPath);

        // 校验SLX文件是否存在
        if (!slxFile.exists()) {
            System.out.println("错误: 指定的SLX文件不存在 - " + slxPath);
            return;
        }

        // 执行核心处理流程
        SlxProcessor processor = new SlxProcessor();
        processor.process(slxFile);

        System.out.println("===== 自动布局完成 =====");
        System.out.println("输出文件: " + new File("work/result.slx").getAbsolutePath());
    }
}