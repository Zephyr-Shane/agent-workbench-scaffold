/*
 Navicat Premium Dump SQL

 Source Server         : my
 Source Server Type    : MySQL
 Source Server Version : 80409 (8.4.9)
 Source Host           : localhost:3306
 Source Schema         : ai_agent_platform

 Target Server Type    : MySQL
 Target Server Version : 80409 (8.4.9)
 File Encoding         : 65001

 Date: 08/12/2026 16:06:03
*/

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ----------------------------
-- Table structure for adk_events
-- ----------------------------
DROP TABLE IF EXISTS `adk_events`;
CREATE TABLE `adk_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` varchar(64) NOT NULL COMMENT '所属 ADK 会话 id',
  `event_id` varchar(64) NOT NULL COMMENT 'ADK 事件 id',
  `invocation_id` varchar(64) DEFAULT NULL COMMENT '调用轮次 id',
  `author` varchar(128) DEFAULT NULL COMMENT '事件作者 user/model/tool',
  `timestamp` bigint NOT NULL COMMENT '事件时间戳 epoch millis',
  `event_json` mediumtext NOT NULL COMMENT 'ADK Event 完整 JSON',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_adk_events` (`session_id`,`event_id`),
  KEY `idx_adk_events_session` (`session_id`,`id`)
) ENGINE=InnoDB AUTO_INCREMENT=995 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ADK 事件持久化';

-- ----------------------------
-- Table structure for adk_sessions
-- ----------------------------
DROP TABLE IF EXISTS `adk_sessions`;
CREATE TABLE `adk_sessions` (
  `id` varchar(64) NOT NULL COMMENT 'ADK sessionId（全局唯一）',
  `app_name` varchar(128) NOT NULL COMMENT '应用名（智能体 appName）',
  `user_id` varchar(64) NOT NULL COMMENT 'ADK 会话归属用户',
  `state_json` text COMMENT '会话状态 JSON',
  `created_at` bigint NOT NULL COMMENT '创建时间 epoch millis',
  `last_update_time` bigint NOT NULL COMMENT '最后更新时间 epoch millis',
  PRIMARY KEY (`id`),
  KEY `idx_adk_sessions_user` (`app_name`,`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ADK 会话持久化';

-- ----------------------------
-- Table structure for agent_definition
-- ----------------------------
DROP TABLE IF EXISTS `agent_definition`;
CREATE TABLE `agent_definition` (
  `id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `agent_type` varchar(32) NOT NULL,
  `version` int NOT NULL DEFAULT '1',
  `config_hash` varchar(64) DEFAULT NULL,
  `config_json` mediumtext,
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE',
  `created_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_definition` (`workspace_id`,`agent_type`,`version`),
  KEY `idx_agent_definition_ws` (`workspace_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Agent 定义';

-- ----------------------------
-- Table structure for agent_event
-- ----------------------------
DROP TABLE IF EXISTS `agent_event`;
CREATE TABLE `agent_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `run_id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `seq` bigint NOT NULL,
  `type` varchar(64) NOT NULL,
  `payload_json` mediumtext,
  `created_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_event_seq` (`run_id`,`seq`),
  KEY `idx_agent_event_ws` (`workspace_id`,`run_id`,`seq`)
) ENGINE=InnoDB AUTO_INCREMENT=6027 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Agent 事件日志';

-- ----------------------------
-- Table structure for artifact
-- ----------------------------
DROP TABLE IF EXISTS `artifact`;
CREATE TABLE `artifact` (
  `id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `conversation_id` varchar(36) NOT NULL,
  `turn_id` varchar(36) DEFAULT NULL,
  `type` varchar(64) NOT NULL,
  `title` varchar(128) DEFAULT NULL COMMENT '可读标题',
  `version` int NOT NULL DEFAULT '1',
  `parent_artifact_id` varchar(36) DEFAULT NULL,
  `content_hash` varchar(64) NOT NULL,
  `blob_key` varchar(255) NOT NULL,
  `size` bigint NOT NULL DEFAULT '0',
  `status` varchar(16) NOT NULL DEFAULT 'READY',
  `created_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_artifact_version` (`conversation_id`,`type`,`version`),
  KEY `idx_artifact_ws` (`workspace_id`,`conversation_id`,`type`),
  KEY `idx_artifact_hash` (`content_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='产物元数据';

-- ----------------------------
-- Table structure for audit_log
-- ----------------------------
DROP TABLE IF EXISTS `audit_log`;
CREATE TABLE `audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` varchar(36) NOT NULL,
  `actor_id` varchar(64) NOT NULL,
  `action` varchar(64) NOT NULL,
  `resource` varchar(128) DEFAULT NULL,
  `detail` mediumtext,
  `created_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_audit_ws` (`workspace_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审计日志';

-- ----------------------------
-- Table structure for conversation
-- ----------------------------
DROP TABLE IF EXISTS `conversation`;
CREATE TABLE `conversation` (
  `id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `agent_id` varchar(64) NOT NULL,
  `title` varchar(256) DEFAULT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE',
  `last_turn_at` bigint NOT NULL DEFAULT '0',
  `created_at` bigint NOT NULL,
  `state_json` mediumtext COMMENT 'L2 结构化会话状态（摘要 / 事实 / 待办）',
  PRIMARY KEY (`id`),
  KEY `idx_conversation_ws` (`workspace_id`,`last_turn_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话';

-- ----------------------------
-- Table structure for flyway_schema_history
-- ----------------------------
DROP TABLE IF EXISTS `flyway_schema_history`;
CREATE TABLE `flyway_schema_history` (
  `installed_rank` int NOT NULL,
  `version` varchar(50) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `description` varchar(200) COLLATE utf8mb4_unicode_ci NOT NULL,
  `type` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `script` varchar(1000) COLLATE utf8mb4_unicode_ci NOT NULL,
  `checksum` int DEFAULT NULL,
  `installed_by` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `installed_on` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `execution_time` int NOT NULL,
  `success` tinyint(1) NOT NULL,
  PRIMARY KEY (`installed_rank`),
  KEY `flyway_schema_history_s_idx` (`success`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ----------------------------
-- Table structure for memory_item
-- ----------------------------
DROP TABLE IF EXISTS `memory_item`;
CREATE TABLE `memory_item` (
  `id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `scope` varchar(32) NOT NULL,
  `scope_id` varchar(64) DEFAULT NULL,
  `kind` varchar(32) NOT NULL,
  `content` mediumtext NOT NULL,
  `confidence` double NOT NULL DEFAULT '1',
  `embedding` mediumtext,
  `expires_at` bigint DEFAULT NULL,
  `created_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_memory_scope` (`workspace_id`,`scope`,`scope_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='长期记忆';

-- ----------------------------
-- Table structure for platform_asset
-- ----------------------------
DROP TABLE IF EXISTS `platform_asset`;
CREATE TABLE `platform_asset` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_key` varchar(64) NOT NULL COMMENT '所属前端会话 key',
  `user_id` varchar(64) NOT NULL COMMENT '归属用户（guest/username）',
  `agent_type` varchar(16) NOT NULL COMMENT 'drawio/ppt',
  `asset_type` varchar(32) NOT NULL COMMENT '资产类型：drawio_xml/ppt_json 等',
  `summary` varchar(128) DEFAULT NULL COMMENT '摘要（如 12节点/8连线、页数等）',
  `content` mediumtext NOT NULL COMMENT '资产内容（XML/JSON）',
  `created_at` bigint NOT NULL COMMENT '创建时间 epoch millis',
  PRIMARY KEY (`id`),
  KEY `idx_platform_asset_session` (`user_id`,`agent_type`,`session_key`,`id`)
) ENGINE=InnoDB AUTO_INCREMENT=83 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话资产历史';

-- ----------------------------
-- Table structure for platform_model_config
-- ----------------------------
DROP TABLE IF EXISTS `platform_model_config`;
CREATE TABLE `platform_model_config` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` varchar(64) NOT NULL COMMENT '归属正式账号 username',
  `config_key` varchar(64) NOT NULL COMMENT '前端自定义模型 id',
  `name` varchar(64) NOT NULL COMMENT '模型显示名',
  `base_url` varchar(255) DEFAULT NULL,
  `api_key` varchar(255) DEFAULT NULL,
  `completions_path` varchar(128) DEFAULT NULL,
  `model` varchar(64) DEFAULT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `selected` tinyint NOT NULL DEFAULT '0',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_key` (`user_id`,`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='正式账号自定义模型配置';

-- ----------------------------
-- Table structure for platform_session
-- ----------------------------
DROP TABLE IF EXISTS `platform_session`;
CREATE TABLE `platform_session` (
  `session_key` varchar(64) NOT NULL COMMENT '前端会话 id',
  `user_id` varchar(64) NOT NULL COMMENT '归属用户：guest 或正式账号 username',
  `user_type` varchar(16) NOT NULL COMMENT 'guest | official',
  `agent_type` varchar(16) NOT NULL COMMENT 'drawio | ppt',
  `agent_id` varchar(32) DEFAULT NULL COMMENT '智能体 id',
  `backend_session_id` varchar(64) DEFAULT NULL COMMENT 'ADK 后端会话 id',
  `title` varchar(256) DEFAULT NULL COMMENT '会话标题',
  `messages_json` mediumtext COMMENT '聊天记录 JSON',
  `drawio_xml` longtext COMMENT 'Draw.io 图表 XML',
  `manual_edited_at` bigint DEFAULT NULL COMMENT '画布手动微调时间戳(毫秒)',
  `ppt_json` mediumtext COMMENT 'PPT 数据 JSON',
  `last_modified` bigint NOT NULL DEFAULT '0' COMMENT '前端最后修改时间戳(毫秒)',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`session_key`,`user_id`),
  KEY `idx_user_type` (`user_id`,`agent_type`,`last_modified`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话记录';

-- ----------------------------
-- Table structure for platform_user
-- ----------------------------
DROP TABLE IF EXISTS `platform_user`;
CREATE TABLE `platform_user` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `username` varchar(64) NOT NULL COMMENT '登录名',
  `password_hash` varchar(128) NOT NULL COMMENT 'SHA-256(密码明文) 十六进制小写',
  `user_type` varchar(16) NOT NULL DEFAULT 'official' COMMENT 'guest-游客 | official-正式账号',
  `display_name` varchar(64) DEFAULT NULL COMMENT '显示名',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`)
) ENGINE=InnoDB AUTO_INCREMENT=4 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台预置账号';

-- ----------------------------
-- Table structure for quota_usage
-- ----------------------------
DROP TABLE IF EXISTS `quota_usage`;
CREATE TABLE `quota_usage` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `workspace_id` varchar(36) NOT NULL,
  `user_id` varchar(64) NOT NULL,
  `period` varchar(16) NOT NULL,
  `tokens` bigint NOT NULL DEFAULT '0',
  `runs` bigint NOT NULL DEFAULT '0',
  `cost` decimal(18,6) NOT NULL DEFAULT '0.000000',
  `updated_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_quota_period` (`workspace_id`,`user_id`,`period`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='配额用量';

-- ----------------------------
-- Table structure for run
-- ----------------------------
DROP TABLE IF EXISTS `run`;
CREATE TABLE `run` (
  `id` varchar(36) NOT NULL,
  `turn_id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `runtime` varchar(64) NOT NULL,
  `runtime_session_id` varchar(128) DEFAULT NULL,
  `status` varchar(16) NOT NULL DEFAULT 'RUNNING',
  `error_code` varchar(64) DEFAULT NULL,
  `last_seq` bigint NOT NULL DEFAULT '0',
  `started_at` bigint NOT NULL,
  `ended_at` bigint NOT NULL DEFAULT '0',
  `start_claimed_at` bigint DEFAULT NULL COMMENT '启动权抢占时间；NULL 表示尚未被任何请求启动',
  PRIMARY KEY (`id`),
  KEY `idx_run_turn` (`turn_id`),
  KEY `idx_run_ws` (`workspace_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='运行';

-- ----------------------------
-- Table structure for turn
-- ----------------------------
DROP TABLE IF EXISTS `turn`;
CREATE TABLE `turn` (
  `id` varchar(36) NOT NULL,
  `conversation_id` varchar(36) NOT NULL,
  `workspace_id` varchar(36) NOT NULL,
  `seq` int NOT NULL,
  `user_input` mediumtext,
  `status` varchar(16) NOT NULL DEFAULT 'RUNNING',
  `started_at` bigint NOT NULL,
  `ended_at` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_turn_seq` (`conversation_id`,`seq`),
  KEY `idx_turn_ws` (`workspace_id`,`conversation_id`,`seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='轮次';

-- ----------------------------
-- Table structure for workspace
-- ----------------------------
DROP TABLE IF EXISTS `workspace`;
CREATE TABLE `workspace` (
  `id` varchar(36) NOT NULL,
  `name` varchar(128) NOT NULL,
  `owner_id` varchar(64) NOT NULL,
  `plan` varchar(32) NOT NULL DEFAULT 'free',
  `created_at` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_workspace_owner` (`owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='租户';

SET FOREIGN_KEY_CHECKS = 1;
