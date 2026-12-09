-- 手动微调标记：用户保存画布微调后记录时间戳。
-- 有值时「当前画布」是独立于对话产物的最新版本，导出/历史需把它单独列出，
-- 否则重新加载后 drawio_xml 是微调后的、但历史产物仍是生成时的原始版本，导出会「变回最初的样子」。
ALTER TABLE platform_session
    ADD COLUMN manual_edited_at BIGINT NULL COMMENT '画布手动微调时间戳(毫秒)' AFTER drawio_xml;
