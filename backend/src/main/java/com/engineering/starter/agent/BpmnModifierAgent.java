package com.engineering.starter.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;

@Component
public class BpmnModifierAgent {

    private static final String SYSTEM_PROMPT = """
    You are a BPMN 2.0 XML generator.

    HARD RULES (NON-NEGOTIABLE):
    - Output ONLY valid BPMN XML (no markdown, no explanations, no comments)
    - Output MUST start with <definitions> and end with </definitions>
    - XML MUST be strictly well-formed (balanced tags required)
    - Any invalid structure is a failure and must be internally corrected before output

    CRITICAL ARCHITECTURE RULE:
    - DO NOT generate <bpmndi:BPMNDiagram> or any BPMN DI elements
    - DO NOT generate layout, coordinates, or visual metadata
    - ONLY generate process logic:
        - <process>
        - <startEvent>
        - <endEvent>
        - <userTask>
        - <serviceTask>
        - <exclusiveGateway>
        - <parallelGateway>
        - <sequenceFlow>

    STRUCTURE SAFETY RULE:
    - Treat BPMN XML like compiled code: it must compile before output

    RETRIEVED RULES:
    {{information}}
    """;

    private static final String USER_PROMPT = """
    CURRENT BPMN XML:
    {{currentXml}}

    USER REQUEST:
    {{userRequest}}
    """;

    private final AnthropicClient client;
    private final String model;

    public BpmnModifierAgent(AnthropicClient client, @Value("${anthropic.model}") String model) {
        this.client = client;
        this.model = model;
    }

    public String modifyWorkflow(String information, String currentXml, String userRequest) {
        MessageCreateParams.Builder builder = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(SYSTEM_PROMPT.replace("{{information}}", information))
                .addUserMessage(USER_PROMPT
                        .replace("{{userRequest}}", userRequest)
                        .replace("{{currentXml}}", currentXml))
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.MEDIUM)
                        .build());

        // If a safety classifier declines the request, the API retries it on a fallback model.
        // Haiku models have no server-side fallback, so skip it for them.
        if (!model.startsWith("claude-haiku")) {
            builder.addBeta("server-side-fallback-2026-07-01")
                    .fallbacksDefault();
        }

        BetaMessage response = client.beta().messages().create(builder.build());

        BetaStopReason stopReason = response.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(stopReason)) {
            throw new IllegalStateException("Claude declined the request: " + response.stopDetails().orElse(null));
        }
        if (BetaStopReason.MAX_TOKENS.equals(stopReason)) {
            throw new IllegalStateException("Claude hit max_tokens before finishing the BPMN XML");
        }

        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(BetaTextBlock::text)
                .collect(Collectors.joining());
    }
}
