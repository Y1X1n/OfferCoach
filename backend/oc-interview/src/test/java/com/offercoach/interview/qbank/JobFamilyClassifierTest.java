package com.offercoach.interview.qbank;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JobFamilyClassifierTest {

    @Test
    void infersFamilyFromTitleFirst() {
        assertThat(JobFamilyClassifier.infer("高级后端工程师", "负责订单系统，熟悉 Redis 与 Kafka"))
                .isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("AI Agent 工程师", "负责 RAG、MCP 与工具调用"))
                .isEqualTo("AI-Agent");
        assertThat(JobFamilyClassifier.infer("高级前端工程师", "负责 Vue 与浏览器性能优化")).isEqualTo("前端");
        assertThat(JobFamilyClassifier.infer("数据分析师", "负责指标体系与数仓建设")).isEqualTo("数据");
        assertThat(JobFamilyClassifier.infer("测试开发工程师", "负责自动化测试与质量保障")).isEqualTo("测试");
        assertThat(JobFamilyClassifier.infer("算法工程师", "负责推荐算法与数据结构")).isEqualTo("算法");
        assertThat(JobFamilyClassifier.infer("系统架构师", "负责高可用与高并发架构设计")).isEqualTo("系统设计");
    }

    @Test
    void fallsBackToBodyWhenTitleHasNoSignal() {
        assertThat(JobFamilyClassifier.infer("工程师", "3 年以上 Java 后端经验，熟悉 Spring 与 MySQL"))
                .isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("工程师", "负责大模型 Agent 与向量检索")).isEqualTo("AI-Agent");
    }

    @Test
    void normalizesAliasesAndUnknownValues() {
        assertThat(JobFamilyClassifier.normalize("BACKEND")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.normalize("ai")).isEqualTo("AI-Agent");
        assertThat(JobFamilyClassifier.normalize("system_design")).isEqualTo("系统设计");
        assertThat(JobFamilyClassifier.normalize("后端")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.normalize("未知岗位")).isEqualTo("通用");
        assertThat(JobFamilyClassifier.normalize(null)).isEqualTo("通用");
    }

    @Test
    void doesNotMatchTechKeywordsInsideOtherWords() {
        assertThat(JobFamilyClassifier.infer("Email Marketing Specialist", "负责 email 营销与 training 计划"))
                .isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("Go-to-Market Manager", "制定 go-to-market 策略"))
                .isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("Sales Agent", "负责客户开发与续约")).isEqualTo("通用");
    }

    @Test
    void keepsNonTechnicalTitlesOutOfTechnicalFamilies() {
        assertThat(JobFamilyClassifier.infer("AI 产品经理", "负责大模型 Agent 与 RAG 产品规划"))
                .isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("注册护士", "负责临床护理、静脉穿刺与患者沟通")).isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("销售代表", "熟悉 Java 与 CRM 系统")).isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("会计", "负责报表与税务申报")).isEqualTo("通用");
    }

    @Test
    void bodySignalsNeedMoreThanOneKeyword() {
        assertThat(JobFamilyClassifier.infer("客户经理", "偶尔使用 Excel 报表")).isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 Redis")).isEqualTo("后端");
    }

    @Test
    void recognisesNewEngineeringRoleAliases() {
        assertThat(JobFamilyClassifier.infer("运维工程师", "负责 Linux 与 Kubernetes 集群"))
                .isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("DevOps Engineer", "CI/CD, docker, kubernetes"))
                .isEqualTo("后端");
        assertThat(JobFamilyClassifier.normalize("运维")).isEqualTo("后端");
    }

    @Test
    void recognisesGoAndSparseTechnicalJd() {
        assertThat(JobFamilyClassifier.infer("Go 开发工程师", "Go")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("Go 工程师", "Go")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("高级开发工程师", "Java")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("销售工程师", "熟悉 Java 与 CRM 系统")).isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("Go-to-Market Manager", "制定 go-to-market 策略"))
                .isEqualTo("通用");
        assertThat(JobFamilyClassifier.infer("项目经理", "负责交付与协调")).isEqualTo("通用");
    }

    @Test
    void distinguishesTechnicalFamily() {
        assertThat(JobFamilyClassifier.isTechnical("后端")).isTrue();
        assertThat(JobFamilyClassifier.isTechnical("AI-Agent")).isTrue();
        assertThat(JobFamilyClassifier.isTechnical("通用")).isFalse();
        assertThat(JobFamilyClassifier.isTechnical("护士")).isFalse();
        assertThat(JobFamilyClassifier.isTechnical(null)).isFalse();
    }

    @Test
    void detectsNonTechnicalTitles() {
        assertThat(JobFamilyClassifier.isNonTechnicalTitle("注册护士")).isTrue();
        assertThat(JobFamilyClassifier.isNonTechnicalTitle("AI 产品经理")).isTrue();
        assertThat(JobFamilyClassifier.isNonTechnicalTitle("Sales Manager")).isTrue();
        assertThat(JobFamilyClassifier.isNonTechnicalTitle("市场数据分析师")).isFalse();
        assertThat(JobFamilyClassifier.isNonTechnicalTitle("后端工程师")).isFalse();
    }

    @Test
    void asciiKeywordsRequireWordBoundary() {
        // ai 不应命中 maintain/domain/email/daily/training 等子串
        assertThat(JobFamilyClassifier.infer("运营专员", "maintain domain email daily training operation"))
                .isEqualTo("通用");
        // go / qa / cv / web 同样不能子串误判
        assertThat(JobFamilyClassifier.infer("产品经理", "good quality recv cobweb"))
                .isEqualTo("通用");
    }

    @Test
    void asciiKeywordsStillMatchStandaloneWords() {
        assertThat(JobFamilyClassifier.infer("AI Engineer", "build llm agents with prompt tuning"))
                .isEqualTo("AI-Agent");
        assertThat(JobFamilyClassifier.infer("后端开发", "熟悉 Go 与 MySQL")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("测试工程师", "负责 QA 与回归")).isEqualTo("测试");
    }

    @Test
    void asciiKeywordsMatchNumberSuffixesAndCompoundTerms() {
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 SpringBoot 与 MySQL8")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 Vue3 与 React18")).isEqualTo("前端");
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 Java8")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 CSS3")).isEqualTo("前端");
        assertThat(JobFamilyClassifier.infer("工程师", "Web3 方向")).isEqualTo("前端");
        assertThat(JobFamilyClassifier.infer("工程师", "AIGC 产品研发")).isEqualTo("AI-Agent");
        assertThat(JobFamilyClassifier.infer("工程师", "使用 Golang 开发服务")).isEqualTo("后端");
    }

    @Test
    void asciiKeywordBoundariesAvoidCrossFamilySubstringHits() {
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 JavaScript 与 TypeScript 前端开发"))
                .isEqualTo("前端");
        assertThat(JobFamilyClassifier.infer("工程师", "熟悉 Java 后端开发")).isEqualTo("后端");
        assertThat(JobFamilyClassifier.infer("工程师", "了解 reactive programming")).isNotEqualTo("前端");
    }
}
