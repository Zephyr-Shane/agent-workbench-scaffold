-- 产物可读标题：由场景运行时（如 DrawIO 的语义图 done 行）提供，用于历史列表与导出弹窗。
ALTER TABLE artifact
    ADD COLUMN title VARCHAR(128) NULL COMMENT '可读标题' AFTER type;
