package com.xiaodoucheng.insightagent.controller;

import com.xiaodoucheng.insightagent.common.Result;
import com.xiaodoucheng.insightagent.service.EvalService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/eval")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    /** 跑一轮评估（同步，8 道题大概一到三分钟），返回汇总和每题结果。 */
    @PostMapping("/run/{datasetId}")
    public Result runEval(@PathVariable Long datasetId) {
        return evalService.runEval(datasetId);
    }

    @GetMapping("/runs")
    public Result listRuns() {
        return evalService.listRuns();
    }

    @GetMapping("/runs/{id}")
    public Result getRun(@PathVariable Long id) {
        return evalService.getRun(id);
    }

    /** 性能测试：并发调概况加分组统计，返回平均/P95/最大延迟和吞吐量。 */
    @PostMapping("/perf/{datasetId}")
    public Result perfTest(@PathVariable Long datasetId,
                           @RequestParam(defaultValue = "5") int concurrency,
                           @RequestParam(defaultValue = "20") int requests) {
        return evalService.perfTest(datasetId, concurrency, requests);
    }
}
