import request from '@/utils/request'
import type { Result } from '@/utils/request'

export interface ConversationVO {
  id: number
  type: string
  elderId: number
  elderName: string
  peerName: string
  peerRole: string
  peerUserId: number
  lastMessage: string
  lastMessageTime: string
  unreadCount: number
  status: string
  createTime: string
}

/** 「新建对话」的可选对象，由后端按当前登录角色给出 */
export interface ChatPeer {
  type: string
  elderId: number
  elderName: string
  peerUserId: number
  peerName: string
  peerRole: string
  serviceId?: number
  familyUserId?: number
  subtitle?: string
}

export interface Attachment {
  id?: number
  fileName: string
  fileType: string
  filePath: string
  fileSize: number
}

export interface MessageVO {
  id: number
  conversationId: number
  senderId: number
  senderRole: string
  senderName: string
  content: string
  contentType: string
  isRead: number
  createTime: string
  attachments?: Attachment[]
}

export function getConversations() {
  return request.get<Result<ConversationVO[]>>('/chat/conversations')
}

export function getMessages(conversationId: number) {
  return request.get<Result<MessageVO[]>>(`/chat/conversations/${conversationId}/messages`)
}

export function sendMessage(conversationId: number, data: { content: string; contentType?: string; attachments?: Attachment[] }) {
  return request.post<Result<MessageVO>>(`/chat/conversations/${conversationId}/messages`, data)
}

/**
 * 新建会话。
 * 家属端只需 serviceUserId；专家/陪护端传 familyUserId（peerUserId 为家属账号），
 * 后端按登录角色自动判定会话方向。
 */
export function createConversation(data: {
  type: string
  elderId: number
  serviceUserId?: number
  familyUserId?: number
  serviceId?: number
}) {
  return request.post<Result<number>>('/chat/conversations', data)
}

/** 当前账号可发起会话的对象列表（各端「新建对话」共用） */
export function getChatPeers(type?: string) {
  return request.get<Result<ChatPeer[]>>('/chat/peers', { params: type ? { type } : {} })
}

export function markConversationRead(conversationId: number) {
  return request.put<Result<boolean>>(`/chat/conversations/${conversationId}/read`)
}

export function uploadFile(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return request.post<Result<Attachment>>('/chat/upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
}
