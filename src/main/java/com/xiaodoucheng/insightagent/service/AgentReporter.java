package com.xiaodoucheng.insightagent.service;

import com.xiaodoucheng.insightagent.entity.AgentTaskStep;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Supplier;

/**
 * 结果汇总：把每一步查到的数据交给模型生成最终回答。
 * 回答里的数字只能来自步骤结果，失败的步骤要明确说明，不许把缺失结果编造成结论。
 */
@Slf4j
@Service
public class AgentReporter {

    private final ChatClient chatClient;

    public AgentReporter(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    public String report(String question, String goal, List<AgentTaskStep> steps) {
        StringBuilder context = new StringBuilder();
        for (AgentTaskStep step : steps) {
            context.append("第 ").append(step.getStepNo()).append(" 步（")
                    .append(step.getDescription()).append("）：");
            if ("SUCCESS".equals(step.getStatus())) {
                context.append("\n").append(step.getResultSummary()).append("\n\n");
            } else {
                context.append("执行失败，原因：").append(step.getErrorMessage()).append("\n\n");
            }
        }
        return callWithRetry(() -> chatClient.prompt()
                .system("""
                        你是数据分析助手。下面是按计划分步查到的数据，你要汇总成最终回答。
                        回答中的统计数字只能使用下面给出的数据，不许编造。
                        如果某一步执行失败，要在回答里明确指出哪一步没查成、原因是什么，不要假装有那个结果。""")
                .user("用户问题：" + question + "\n任务目标：" + goal + "\n\n分步结果：\n" + context)
                .call()
                .content(), "任务汇总");
    }

    private String callWithRetry(Supplier<String> call, String scene) {
        Exception last = null;
        for (int i = 1; i <= 3; i++) {
            try {
                return call.get();
            } catch (Exception e) {
                last = e;
                log.warn("{} 第 {} 次调用失败", scene, i, e);
                if (i < 3) {
                    try {
                        Thread.sleep(500L * i);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
        throw new RuntimeException(last);
    }
}
