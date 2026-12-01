package com.offercoach.interview.qbank;

import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * question_bank 访问：检索只取 PUBLISHED，导入以 (source_repo, source_path) 幂等。
 */
@Mapper
public interface QuestionBankMapper {

    /**
     * 按岗位检索：优先带参考答案的题。
     *
     * <p>排序键必须是 {@code has_reference_answer}（STORED 生成列）而不是 CASE 表达式——
     * 表达式排序走不了索引，一个岗位上万条待排序（见 V202611280002）。</p>
     */
    @Select(
            """
            SELECT id, title, job_family, dimension, difficulty,
                   array_to_string(tags, chr(31)) AS tags_joined,
                   stem, reference_answer, scoring_points::text AS scoring_points,
                   source_repo, company, quality_score
            FROM question_bank
            WHERE status = 'PUBLISHED' AND lower(job_family) = lower(#{jobFamily})
            ORDER BY has_reference_answer DESC, id
            LIMIT #{limit}
            """)
    List<QuestionBankDO> selectPublishedByFamily(@Param("jobFamily") String jobFamily, @Param("limit") int limit);

    @Select(
            """
            SELECT id, title, job_family, dimension, difficulty,
                   array_to_string(tags, chr(31)) AS tags_joined,
                   stem, reference_answer, scoring_points::text AS scoring_points,
                   source_repo, company, quality_score
            FROM question_bank
            WHERE status = 'PUBLISHED'
            ORDER BY has_reference_answer DESC, id
            LIMIT #{limit}
            """)
    List<QuestionBankDO> selectPublished(@Param("limit") int limit);

    @Select(
            """
            <script>
            WITH recent AS (
                SELECT id FROM interview_session
                WHERE user_id = #{userId} AND id != #{sessionId}
                ORDER BY created_at DESC, id DESC LIMIT 5
            ), excluded AS (
                SELECT DISTINCT question.bank_question_id
                FROM interview_question question JOIN recent ON recent.id = question.session_id
                WHERE question.bank_question_id IS NOT NULL
            )
            <if test="!keywords.isEmpty()">
                , keywords(word, pattern) AS (
                    VALUES
                    <foreach item="word" collection="keywords" separator=",">
                        (CAST(#{word} AS text), '%' ||
                            replace(replace(replace(#{word}, '!', '!!'), '%', '!%'), '_', '!_') || '%')
                    </foreach>
                ), matches AS (
                    SELECT id, COUNT(*) AS hits FROM (
                        SELECT q.id, k.word FROM keywords k JOIN question_bank q ON (
                            q.tags @&gt; ARRAY[k.word]
                            OR q.stem ILIKE k.pattern ESCAPE '!'
                            OR q.title ILIKE k.pattern ESCAPE '!'
                            OR q.title % k.word OR q.stem % k.word
                        )
                        WHERE q.status = 'PUBLISHED' AND lower(q.job_family) = lower(#{family})
                          AND lower(q.language) LIKE #{language} || '%'
                    ) matched GROUP BY id
                )
            </if>
            , ranked AS (
                SELECT q.id, q.title, q.job_family, q.dimension, q.difficulty,
                       array_to_string(q.tags, chr(31)) AS tags_joined,
                       q.stem, q.reference_answer, q.scoring_points::text AS scoring_points,
                       q.source_repo, q.company, q.quality_score,
                       row_number() OVER (PARTITION BY q.dimension ORDER BY
                          <if test="!keywords.isEmpty()">matches.hits DESC,</if>
                          q.has_reference_answer DESC, q.id) AS rank
                FROM question_bank q
                <if test="!keywords.isEmpty()">JOIN matches ON matches.id = q.id</if>
                WHERE q.status = 'PUBLISHED' AND lower(q.job_family) = lower(#{family})
                          AND lower(q.language) LIKE #{language} || '%'
                AND q.dimension IN
                <foreach item="dimension" collection="dimensions" open="(" separator="," close=")">
                    #{dimension}
                </foreach>
                AND NOT EXISTS (SELECT 1 FROM excluded WHERE bank_question_id = q.id)
            )
            SELECT * FROM ranked WHERE rank &lt;= #{limitPerDimension}
            </script>
            """)
    List<QuestionBankDO> recall(
            @Param("family") String family,
            @Param("keywords") List<String> keywords,
            @Param("dimensions") java.util.Set<String> dimensions,
            @Param("limitPerDimension") int limitPerDimension,
            @Param("userId") long userId,
            @Param("sessionId") long sessionId,
            @Param("language") String language);

    @Insert(
            """
            INSERT INTO question_bank
                (title, job_family, dimension, difficulty, tags, stem, reference_answer, scoring_points,
                 source, source_repo, source_path, source_url, source_license, company, language, status,
                 embedding_status, created_at, updated_at)
            VALUES
                (#{title}, #{jobFamily}, #{dimension}, #{difficulty},
                 CASE WHEN #{tagsJoined} = '' THEN '{}'::text[] ELSE string_to_array(#{tagsJoined}, chr(31)) END,
                 #{stem}, #{referenceAnswer}, CAST(#{scoringPoints,jdbcType=VARCHAR} AS jsonb),
                 'IMPORT', #{sourceRepo}, #{sourcePath}, #{sourceUrl}, #{sourceLicense}, #{company}, #{language},
                 'PUBLISHED', 'READY', now(), now())
            ON CONFLICT (source_repo, source_path, stem_hash) DO NOTHING
            """)
    int insertImported(
            @Param("title") String title,
            @Param("jobFamily") String jobFamily,
            @Param("dimension") String dimension,
            @Param("difficulty") String difficulty,
            @Param("tagsJoined") String tagsJoined,
            @Param("stem") String stem,
            @Param("referenceAnswer") String referenceAnswer,
            @Param("scoringPoints") String scoringPoints,
            @Param("sourceRepo") String sourceRepo,
            @Param("sourcePath") String sourcePath,
            @Param("sourceUrl") String sourceUrl,
            @Param("sourceLicense") String sourceLicense,
            @Param("company") String company,
            @Param("language") String language);
}
