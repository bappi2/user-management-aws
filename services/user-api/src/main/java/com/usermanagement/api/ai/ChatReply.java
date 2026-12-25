package com.usermanagement.api.ai;

import com.usermanagement.api.quotas.Usage;
import java.util.List;

/**
 * The answer to one chat question plus what the handler needs for the response and the log.
 *
 * @param reply      text for the user
 * @param toolsUsed  tools that ran successfully, in order, without duplicates (API field "toolsUsed")
 * @param quota      usage after counting this question (API field "quota")
 * @param tokens     all model calls of this question together (log only: cost measurement)
 * @param modelCalls how many model calls it took (log only)
 * @param stopReason why the last model call stopped (log only)
 * @param toolErrors "tool: code" or "tool: code: details" for every tool call that didn't succeed (log only)
 * @param guard      what the ContentGuard did (log only, 6.2f)
 */
public record ChatReply(String reply, List<String> toolsUsed, Usage quota, AiUsage tokens, int modelCalls,
                        StopReason stopReason, List<String> toolErrors, GuardReport guard) {

    public ChatReply {
        toolsUsed = List.copyOf(toolsUsed);
        toolErrors = List.copyOf(toolErrors);
    }

    /** Same answer with the guard's report and, if the output check blocked, a replaced text. */
    ChatReply withGuard(String newReply, GuardReport report) {
        return new ChatReply(newReply, toolsUsed, quota, tokens, modelCalls, stopReason, toolErrors, report);
    }
}
