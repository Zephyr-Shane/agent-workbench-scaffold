package cn.szenith.ai.domain.platform.artifact;

/**
 * CAS Blob 存储。相同内容只存一份。
 */
public interface BlobStore {

    /**
     * 写入内容，按内容 hash 去重。
     *
     * @return blob key
     */
    String put(String contentHash, byte[] content);

    byte[] get(String blobKey);

    boolean exists(String blobKey);
}
