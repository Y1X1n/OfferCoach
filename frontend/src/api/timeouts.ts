/**
 * 同步 AI / 外部工具接口的前端超时预算（毫秒）。
 *
 * <p>必须大于后端对应预算，避免前端先于后端超时导致「后端成功、前端报错」：
 * 同步 AI 60s、搜索 60s、抓取 90s、TTS 120s、ASR 180s，另留网络与序列化余量。</p>
 */
export const SYNC_AI_TIMEOUT_MS = 70_000
/** 联网搜索工具预算 60s + 余量。 */
export const JD_SEARCH_TIMEOUT_MS = 70_000
/**
 * JD 链接预览最坏路径：抓取 90s → 搜索兜底 60s → AI 结构化 60s，
 * 再预留传输与入库余量；单设 70s 会在兜底路径必然提前超时。
 */
export const JD_PREVIEW_TIMEOUT_MS = 220_000
/** TTS 工具预算 120s + 余量。 */
export const TTS_TIMEOUT_MS = 130_000
/** 语音作答先同步 ASR（180s），表单默认的 120s 不够。 */
export const ASR_TIMEOUT_MS = 200_000
