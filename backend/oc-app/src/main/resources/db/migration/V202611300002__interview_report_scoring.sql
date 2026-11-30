ALTER TABLE interview_report
    ADD COLUMN scoring_version SMALLINT NOT NULL DEFAULT 1,
    ADD COLUMN scoring_revision INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN scoring_stats JSONB;

COMMENT ON COLUMN interview_report.scoring_version IS '1 为历史反馈平均口径，2 为含跳过和未答零分的逐题口径';
COMMENT ON COLUMN interview_report.scoring_revision IS '每次发布新评分快照时递增';
COMMENT ON COLUMN interview_report.scoring_stats IS '已评分表现、覆盖率及逐题状态计数';
