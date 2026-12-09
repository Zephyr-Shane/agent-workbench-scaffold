-- 轮次附件：用户输入携带的多模态内容（图片等）。
-- 以 JSON 存储（[{name,mimeType,dataBase64}]），随 turn 一起落库，
-- 运行时在 start 时重新组装成模型 inline data，保证断线重连 / 进程重启后仍可复现。
ALTER TABLE turn
    ADD COLUMN attachments_json MEDIUMTEXT NULL COMMENT '本轮用户输入附件 JSON（多模态）' AFTER user_input;
