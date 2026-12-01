ALTER TABLE interview_session ADD COLUMN scoring_context JSONB;
COMMENT ON COLUMN interview_session.scoring_context IS '发布题目时冻结的岗位、简历及评分规则版本快照';

INSERT INTO prompt_template (code, name, scene, description)
VALUES ('question_follow_up', '面试追问', 'QUESTION_FOLLOW_UP', '根据原题和回答生成单题追问')
ON CONFLICT (code) DO NOTHING;
