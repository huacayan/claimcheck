package com.claimcheck.analyze;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 被核验仓库的只读上下文：文件清单（一次遍历，探针共用）、读文件。
 * 遍历时跳过 node_modules / .git / target / dist 等构建与依赖目录。
 */
public class RepoContext {
    public final Path root;
    private List<String> files;

    private static final Set<String> SKIP_DIRS = new HashSet<>(Arrays.asList(
            "node_modules", ".git", "target", "dist", ".venv", "__pycache__",
            ".idea", ".vscode", ".gradle", ".cache", "tmp", ".next", "coverage", ".hana",
            // 自带的演示仓库，不属于项目自身的代码/建表脚本；
            // 注：release/ 不跳过（目录里也有 .sql，TABLE_COUNT 按表名去重，不会重复计数）
            "samples"
    ));

    private static final int MAX_FILES = 40000;
    private static final long MAX_READ_BYTES = 4L * 1024 * 1024;

    public RepoContext(Path root) {
        this.root = root;
    }

    public List<String> files() {
        if (files != null) return files;
        List<String> out = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root)) {
                        Path fn = dir.getFileName();
                        String n = fn == null ? "" : fn.toString();
                        if (SKIP_DIRS.contains(n)) return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (out.size() < MAX_FILES) {
                        out.add(root.relativize(file).toString().replace('\\', '/'));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) { }
        files = out;
        return files;
    }

    public String read(String rel, int maxChars) {
        try {
            Path p = root.resolve(rel);
            if (!Files.isRegularFile(p)) return null;
            if (Files.size(p) > MAX_READ_BYTES) return null;
            String s = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            return s.length() > maxChars ? s.substring(0, maxChars) : s;
        } catch (Exception e) {
            return null;
        }
    }

    public String read(String rel) {
        return read(rel, 2_000_000);
    }
}
