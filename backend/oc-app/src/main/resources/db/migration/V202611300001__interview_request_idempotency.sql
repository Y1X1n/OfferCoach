CREATE TABLE interview_request (
    session_id BIGINT NOT NULL REFERENCES interview_session(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL,
    operation VARCHAR(12) NOT NULL CHECK (operation IN ('ANSWER', 'FOLLOW_UP')),
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    attempt_token UUID NOT NULL,
    lease_until TIMESTAMPTZ NOT NULL,
    result_id BIGINT,
    PRIMARY KEY (session_id, user_id, operation, idempotency_key)
);

COMMENT ON TABLE interview_request IS '按会话、用户和操作保存作答与追问的请求摘要、执行租约和可重放结果';
COMMENT ON COLUMN interview_request.result_id IS 'ANSWER 对应 interview_answer.id，FOLLOW_UP 对应 interview_question.id';

-- 修复旧版提前作答追问造成的游标越过原题，保留已答和跳过记录。
UPDATE interview_session s
SET current_seq = COALESCE(
    (SELECT MIN(q.seq) FROM interview_question q
     WHERE q.session_id = s.id AND q.status IN ('PENDING', 'ASKED')),
    s.question_count + 1)
WHERE s.status IN ('READY', 'IN_PROGRESS', 'PAUSED')
  AND s.current_seq IS DISTINCT FROM COALESCE(
    (SELECT MIN(q.seq) FROM interview_question q
     WHERE q.session_id = s.id AND q.status IN ('PENDING', 'ASKED')),
    s.question_count + 1);
