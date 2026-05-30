import java.io.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class ZipUtils {
    // 解压ZIP文件（保持原目录结构）
    public static void unzip(File zipFile, File destDir) throws IOException {
        if (!destDir.exists()) {
            destDir.mkdirs();
        }

        byte[] buffer = new byte[4096];
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String entryName = entry.getName();
                // 跳过空条目和目录（目录会在创建文件时自动生成）
                if (entryName == null || entryName.isEmpty() || entry.isDirectory()) {
                    continue;
                }

                File targetFile = new File(destDir, entryName);
                // 确保父目录存在
                File parentDir = targetFile.getParentFile();
                if (parentDir != null && !parentDir.exists()) {
                    parentDir.mkdirs();
                }

                // 写入文件
                try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                    int len;
                    while ((len = zis.read(buffer)) > 0) {
                        fos.write(buffer, 0, len);
                    }
                }
                zis.closeEntry();
            }
        }
    }

    // 打包目录为ZIP（严格保持原目录结构，无多余目录/空条目）
    public static void zipDirectory(File sourceDir, File zipFile) throws IOException {
        if (!sourceDir.exists() || !sourceDir.isDirectory()) {
            throw new IOException("源目录不存在或不是目录: " + sourceDir.getAbsolutePath());
        }

        try (FileOutputStream fos = new FileOutputStream(zipFile);
             ZipOutputStream zos = new ZipOutputStream(fos)) {

            // 获取源目录的绝对路径（用于计算相对路径）
            String sourceAbsPath = sourceDir.getCanonicalPath();
            // 递归打包所有文件
            packDirectory(sourceDir, sourceAbsPath, zos);
        }
    }

    // 递归打包目录中的文件
    private static void packDirectory(File dir, String sourceAbsPath, ZipOutputStream zos) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) return;

        byte[] buffer = new byte[4096];
        for (File file : files) {
            if (file.isDirectory()) {
                // 递归处理子目录
                packDirectory(file, sourceAbsPath, zos);
            } else {
                // 计算相对路径（保持原目录结构）
                String fileAbsPath = file.getCanonicalPath();
                String entryName = fileAbsPath.substring(sourceAbsPath.length() + 1);
                // 转换为Unix风格路径分隔符（SLX要求）
                entryName = entryName.replace(File.separatorChar, '/');

                // 创建ZIP条目（确保不以/结尾）
                ZipEntry entry = new ZipEntry(entryName);
                zos.putNextEntry(entry);

                // 写入文件内容
                try (FileInputStream fis = new FileInputStream(file)) {
                    int len;
                    while ((len = fis.read(buffer)) > 0) {
                        zos.write(buffer, 0, len);
                    }
                }
                zos.closeEntry();
            }
        }
    }
}