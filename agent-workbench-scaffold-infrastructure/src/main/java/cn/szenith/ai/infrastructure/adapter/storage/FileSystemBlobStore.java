package cn.szenith.ai.infrastructure.adapter.storage;

import cn.szenith.ai.domain.platform.artifact.BlobStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 本地文件系统 CAS：以内容 SHA-256 为 key，天然去重。
 *
 * <p>P2 先落地本地实现；P4 可替换为 S3/OSS，接口不变。</p>
 */
@Slf4j
@Component
public class FileSystemBlobStore implements BlobStore {

    private final Path root;

    public FileSystemBlobStore(@Value("${platform.blob.dir:${java.io.tmpdir}/ai-agent-blobs}") String rootDir) {
        this.root = Paths.get(rootDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建 blob 目录: " + root, e);
        }
    }

    @Override
    public String put(String contentHash, byte[] content) {
        String blobKey = keyOf(contentHash);
        Path target = root.resolve(blobKey);
        if (Files.exists(target)) {
            return blobKey;
        }
        try {
            Path parent = target.getParent();
            Files.createDirectories(parent);
            Path temp = Files.createTempFile(parent, "blob-", ".tmp");
            Files.write(temp, content);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicFailure) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return blobKey;
        } catch (IOException e) {
            throw new IllegalStateException("写入 blob 失败: " + blobKey, e);
        }
    }

    @Override
    public byte[] get(String blobKey) {
        if (blobKey == null || blobKey.contains("..")) {
            return null;
        }
        Path path = root.resolve(blobKey).normalize();
        if (!path.startsWith(root) || !Files.exists(path)) {
            return null;
        }
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            log.warn("读取 blob 失败: {}", blobKey, e);
            return null;
        }
    }

    @Override
    public boolean exists(String blobKey) {
        if (blobKey == null || blobKey.contains("..")) {
            return false;
        }
        Path path = root.resolve(blobKey).normalize();
        return path.startsWith(root) && Files.exists(path);
    }

    private String keyOf(String contentHash) {
        if (contentHash == null || contentHash.length() < 4) {
            throw new IllegalArgumentException("非法内容 hash");
        }
        return contentHash.substring(0, 2) + "/" + contentHash.substring(2, 4) + "/" + contentHash;
    }
}
