export interface Response<T> {
    code: string;
    info: string;
    data: T;
}

export interface AiAgentConfigResponseDTO {
    agentId: string;
    agentName: string;
    agentDesc: string;
}

export interface CreateSessionRequestDTO {
    agentId: string;
    userId: string;
}

export interface CreateSessionResponseDTO {
    sessionId: string;
}

export interface ChatRequestDTO {
  agentId: string;
  userId: string;
  sessionId: string;
  message: string;
  /** 前端会话 key（可选）：后端在生成完成时据此权威落库资产快照 */
  sessionKey?: string;
  /** 多模态附件（图片等）：旧链路暂不支持，仅内核链路消费 */
  attachments?: { name: string; mimeType: string; dataBase64: string }[];
  customBaseUrl?: string;
  customApiKey?: string;
  customCompletionsPath?: string;
  customModel?: string;
}

export interface ChatResponseDTO {
    content: string;
    type: string;
}
