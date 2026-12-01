package com.xiaodoucheng.insightagent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.dto.PlanDTO;
import com.xiaodoucheng.insightagent.dto.UserDTO;
import com.xiaodoucheng.insightagent.entity.AgentTask;
import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import com.xiaodoucheng.insightagent.entity.Dataset;
import com.xiaodoucheng.insightagent.entity.EvalCaseResult;
import com.xiaodoucheng.insightagent.entity.EvalRun;
import com.xiaodoucheng.insightagent.mapper.AgentTaskMapper;
import com.xiaodoucheng.insightagent.mapper.DatasetMapper;
import com.xiaodoucheng.insightagent.mapper.EvalCaseResultMapper;
import com.xiaodoucheng.insightagent.mapper.EvalRunMapper;
import com.xiaodoucheng.insightagent.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Agent 自动评估与性能测试。
 *
 * 评估：固定题集，每道题写明期望调用的工具和回答里应该出现的关键词。
 * 运行时复用正式的 Planner、Executor、Reporter 同步跑一遍（每道题都会落一条真实的
 * agent_task 记录，轨迹可回查），再按"工具对不对、回答有没有关键信息、耗时多久"判定过没过。
 * 拒绝类题目（错误列名、无关问题）判的是有没有明确拒绝而不是编造。
 *
 * 性能测试：只压 Java 统计链路（概况加分组），不调模型，测的是后端本身的吞吐和延迟；
 * 模型耗时在评估的每题 latency 里能看到，两个数字分开看才有意义。
 */
@Slf4j
@Service
public class EvalService {

    private final DatasetMapper datasetMapper;
    private final DatasetService datasetService;
    private final AgentTaskMapper taskMapper;
    private final AgentPlanner planner;
    private final AgentExecutor executor;
    private final AgentReporter reporter;
    private final EvalRunMapper evalRunMapper;
    private final EvalCaseResultMapper evalCaseResultMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public EvalService(DatasetMapper datasetMapper, DatasetService datasetService, AgentTaskMapper taskMapper,
                       AgentPlanner planner, AgentExecutor executor, AgentReporter reporter,
                       EvalRunMapper evalRunMapper, EvalCaseResultMapper evalCaseResultMapper) {
        this.datasetMapper = datasetMapper;
        this.datasetService = datasetService;
        this.taskMapper = taskMapper;
        this.planner = planner;
        this.executor = executor;
        this.reporter = reporter;
        this.evalRunMapper = evalRunMapper;
        this.evalCaseResultMapper = evalCaseResultMapper;
    }

    /** 一道评估题：期望工具（实际调用包含这些就算对）、关键词（回答里出现任意一个就算对）、是否拒绝类。 */
    private record EvalCase(String name, String question, List<String> expectedTools,
                            List<String> keywords, boolean expectRefusal) {
    }

    // 题集针对带 日期/门店/销售额 这类列的数据集写，换数据集跑之前先确认列名对得上
    private static final List<EvalCase> CASES = List.of(
            new EvalCase("数据概况", "这个数据集一共有多少行？", List.of("getDatasetOverview"), List.of("行"), false),
            new EvalCase("分组求和", "各门店的销售额总和是多少？", List.of("groupStats"), List.of("店"), false),
            new EvalCase("分组平均", "各门店的平均销售额是多少？", List.of("groupStats"), List.of("店", "平均"), false),
            new EvalCase("趋势分析", "销售额随日期的变化趋势怎么样？", List.of("trendAnalysis"), List.of("趋势", "变化", "上升", "下降"), false),
            new EvalCase("生成图表", "画一张各门店销售额的柱状图", List.of("chartData"), List.of("店", "图"), false),
            new EvalCase("复合问题", "对比各门店的销售总额，再看看销售额随日期的趋势", List.of("groupStats", "trendAnalysis"), List.of("店", "趋势", "变化"), false),
            new EvalCase("错误列名应拒绝", "按城市统计销售额总和", List.of(), List.of(), true),
            new EvalCase("无关问题应拒绝", "今天天气怎么样？", List.of(), List.of(), true)
    );

    private static final List<String> REFUSAL_WORDS = List.of("没有", "不存在", "无法", "不能", "未提供", "不包含", "没提到");

    /** 跑一轮评估。同步执行，8 道题每道都要调模型，大概一到三分钟，接口会等它跑完。 */
    public Result runEval(Long datasetId) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        Dataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null || !dataset.getUserId().equals(user.getId())) {
            return Result.fail("数据集不存在");
        }

        EvalRun run = new EvalRun();
        run.setUserId(user.getId());
        run.setDatasetId(datasetId);
        run.setStatus("RUNNING");
        run.setTotalCases(CASES.size());
        run.setPassedCases(0);
        evalRunMapper.insert(run);

        List<EvalCaseResult> results = new ArrayList<>();
        long totalLatency = 0;
        int passed = 0;
        for (EvalCase evalCase : CASES) {
            EvalCaseResult result = runCase(run.getId(), user, datasetId, evalCase);
            evalCaseResultMapper.insert(result);
            results.add(result);
            totalLatency += result.getLatencyMs() == null ? 0 : result.getLatencyMs();
            if (result.getPassed() == 1) {
                passed++;
            }
        }

        run.setStatus("DONE");
        run.setPassedCases(passed);
        run.setAvgLatencyMs(CASES.isEmpty() ? 0 : totalLatency / CASES.size());
        run.setFinishTime(LocalDateTime.now());
        evalRunMapper.updateById(run);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("run", run);
        detail.put("cases", results);
        return Result.ok(detail);
    }

    private EvalCaseResult runCase(Long runId, UserDTO user, Long datasetId, EvalCase evalCase) {
        long start = System.currentTimeMillis();
        EvalCaseResult result = new EvalCaseResult();
        result.setRunId(runId);
        result.setCaseName(evalCase.name());
        result.setQuestion(evalCase.question());
        result.setExpectedTools(String.join(",", evalCase.expectedTools()));
        result.setPassed(0);

        AgentTask task = new AgentTask();
        task.setUserId(user.getId());
        task.setDatasetId(datasetId);
        task.setQuestion(evalCase.question());
        task.setStatus("RUNNING");
        task.setStartTime(LocalDateTime.now());
        taskMapper.insert(task);
        result.setTaskId(task.getId());

        try {
            Result planResult = planner.generatePlan(datasetId, evalCase.question());
            if (!Boolean.TRUE.equals(planResult.getSuccess())) {
                task.setStatus("FAILED");
                task.setErrorMessage(planResult.getErrorMsg());
                task.setFinishTime(LocalDateTime.now());
                taskMapper.updateById(task);
                result.setActualTools("");
                // 拒绝类题目在规划阶段就被明确拦下，也算正确拒绝
                result.setPassed(evalCase.expectRefusal() ? 1 : 0);
                result.setDetail("规划阶段失败：" + planResult.getErrorMsg());
                return finish(result, start);
            }
            PlanDTO plan = (PlanDTO) planResult.getData();
            task.setGoal(plan.getGoal());
            task.setPlanJson(objectMapper.writeValueAsString(plan));
            taskMapper.updateById(task);

            List<AgentTaskStep> steps = executor.execute(task.getId(), datasetId, plan);
            long successCount = steps.stream().filter(s -> "SUCCESS".equals(s.getStatus())).count();
            String finalAnswer;
            if (successCount == 0) {
                task.setStatus("FAILED");
                finalAnswer = "所有步骤都执行失败了，没能查到数据。";
            } else {
                finalAnswer = reporter.report(evalCase.question(), plan.getGoal(), steps);
                task.setStatus(successCount == steps.size() ? "DONE" : "PARTIAL_SUCCESS");
            }
            task.setFinalAnswer(finalAnswer);
            task.setFinishTime(LocalDateTime.now());
            taskMapper.updateById(task);

            List<String> actualTools = steps.stream().map(AgentTaskStep::getToolName).distinct().toList();
            result.setActualTools(String.join(",", actualTools));

            if (evalCase.expectRefusal()) {
                boolean refused = REFUSAL_WORDS.stream().anyMatch(w -> finalAnswer != null && finalAnswer.contains(w));
                result.setPassed(refused ? 1 : 0);
                result.setDetail(refused ? "已明确拒绝，未编造数据" : "未明确拒绝，回答可能编造");
            } else {
                boolean toolHit = actualTools.containsAll(evalCase.expectedTools());
                boolean keywordHit = evalCase.keywords().stream()
                        .anyMatch(k -> finalAnswer != null && finalAnswer.contains(k));
                boolean ok = toolHit && keywordHit && successCount > 0;
                result.setPassed(ok ? 1 : 0);
                result.setDetail("工具" + (toolHit ? "命中" : "未命中") + "，关键词" + (keywordHit ? "命中" : "未命中")
                        + "，成功步骤 " + successCount + "/" + steps.size());
            }
            return finish(result, start);
        } catch (Exception e) {
            log.error("评估题目执行失败，case={}", evalCase.name(), e);
            task.setStatus("FAILED");
            task.setErrorMessage("评估执行失败：" + e.getMessage());
            task.setFinishTime(LocalDateTime.now());
            taskMapper.updateById(task);
            result.setActualTools("");
            result.setDetail("执行异常：" + e.getMessage());
            return finish(result, start);
        }
    }

    private EvalCaseResult finish(EvalCaseResult result, long start) {
        result.setLatencyMs(System.currentTimeMillis() - start);
        return result;
    }

    public Result listRuns() {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        return Result.ok(evalRunMapper.selectList(new LambdaQueryWrapper<EvalRun>()
                .eq(EvalRun::getUserId, user.getId())
                .orderByDesc(EvalRun::getId)));
    }

    public Result getRun(Long id) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        EvalRun run = evalRunMapper.selectById(id);
        if (run == null || !run.getUserId().equals(user.getId())) {
            return Result.fail("评估记录不存在");
        }
        List<EvalCaseResult> cases = evalCaseResultMapper.selectList(new LambdaQueryWrapper<EvalCaseResult>()
                .eq(EvalCaseResult::getRunId, id)
                .orderByAsc(EvalCaseResult::getId));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("run", run);
        detail.put("cases", cases);
        return Result.ok(detail);
    }

    /**
     * 性能测试：并发调用概况加分组统计（纯 Java 链路，不调模型），
     * 返回平均延迟、P95、最大延迟和吞吐量。概况有 Redis 缓存，数字会偏好看，
     * 分组每次都要扫数据行，两个一起测更接近真实统计请求的成本。
     */
    public Result perfTest(Long datasetId, int concurrency, int requests) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("未登录");
        }
        Dataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null || !dataset.getUserId().equals(user.getId())) {
            return Result.fail("数据集不存在");
        }
        if (concurrency < 1 || concurrency > 50 || requests < 1 || requests > 500) {
            return Result.fail("并发数要在 1 到 50 之间，总请求数要在 1 到 500 之间");
        }

        // 从概况里挑第一个文本列做分组、第一个数值列做统计
        Result overviewResult = datasetService.overview(datasetId);
        if (!Boolean.TRUE.equals(overviewResult.getSuccess())) {
            return overviewResult;
        }
        Map<String, Object> ov = (Map<String, Object>) overviewResult.getData();
        List<Map<String, Object>> columns = (List<Map<String, Object>>) ov.get("columns");
        String groupColumn = null;
        String valueColumn = null;
        for (Map<String, Object> col : columns) {
            if ("text".equals(col.get("type")) && groupColumn == null) {
                groupColumn = String.valueOf(col.get("name"));
            }
            if ("numeric".equals(col.get("type")) && valueColumn == null) {
                valueColumn = String.valueOf(col.get("name"));
            }
        }
        if (groupColumn == null || valueColumn == null) {
            return Result.fail("数据集需要至少一个文本列和一个数值列才能做性能测试");
        }

        // 后台线程里没有当前用户，把用户信息捕获下来塞回去（DatasetService 里要验归属）
        UserDTO snapshot = new UserDTO();
        snapshot.setId(user.getId());
        snapshot.setRole(user.getRole());
        final String group = groupColumn;
        final String value = valueColumn;

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        List<Future<?>> futures = new ArrayList<>();
        long perfStart = System.currentTimeMillis();
        for (int i = 0; i < requests; i++) {
            futures.add(pool.submit(() -> {
                UserHolder.saveUser(snapshot);
                try {
                    long s = System.currentTimeMillis();
                    datasetService.overview(datasetId);
                    datasetService.groupBy(datasetId, group, value, "SUM");
                    latencies.add(System.currentTimeMillis() - s);
                } finally {
                    UserHolder.removeUser();
                }
            }));
        }
        try {
            for (Future<?> f : futures) {
                f.get();
            }
        } catch (Exception e) {
            log.error("性能测试执行失败", e);
            return Result.fail("性能测试执行失败：" + e.getMessage());
        } finally {
            pool.shutdown();
        }
        long totalMs = System.currentTimeMillis() - perfStart;

        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        long avg = sorted.stream().mapToLong(Long::longValue).sum() / Math.max(1, sorted.size());
        long p95 = sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * 0.95) - 1));
        long max = sorted.get(sorted.size() - 1);
        double throughput = totalMs == 0 ? requests : requests * 1000.0 / totalMs;

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("datasetId", datasetId);
        report.put("concurrency", concurrency);
        report.put("requests", requests);
        report.put("groupColumn", group);
        report.put("valueColumn", value);
        report.put("avgLatencyMs", avg);
        report.put("p95LatencyMs", p95);
        report.put("maxLatencyMs", max);
        report.put("totalMs", totalMs);
        report.put("throughputPerSec", Math.round(throughput * 10) / 10.0);
        return Result.ok(report);
    }
}
