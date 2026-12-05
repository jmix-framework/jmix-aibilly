package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.ApiToken;
import io.jmix.aibilly.entity.ApiUsageRecord;
import io.jmix.aibilly.entity.BillingApplication;
import io.jmix.aibilly.entity.UpstreamProvider;
import io.jmix.core.DataManager;
import io.jmix.core.UnconstrainedDataManager;
import io.jmix.core.security.SystemAuthenticator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Writes one {@link ApiUsageRecord} per metered proxy request. Runs on the proxy's I/O thread
 * after the response has ended, under the system user (there is no Jmix user on that thread).
 * <b>Never throws</b>: a metering failure is logged and swallowed, so it cannot break or delay
 * a response that has already been delivered.
 */
@Component("aibilly_BillingUsageRecorder")
public class BillingUsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(BillingUsageRecorder.class);
    private static final int MODEL_MAX_LENGTH = 255;

    private final DataManager dataManager;
    private final SystemAuthenticator systemAuthenticator;

    public BillingUsageRecorder(DataManager dataManager, SystemAuthenticator systemAuthenticator) {
        this.dataManager = dataManager;
        this.systemAuthenticator = systemAuthenticator;
    }

    /**
     * Persists the usage row; logs and swallows any failure.
     *
     * @param request what happened
     */
    public void record(MeteredRequest request) {
        try {
            systemAuthenticator.runWithSystem(() -> save(request));
        } catch (RuntimeException e) {
            log.warn("Failed to record API usage for token {} ({} {}): {}",
                    request.tokenId(), request.endpoint(), request.statusCode(), e.toString());
        }
    }

    private void save(MeteredRequest request) {
        UnconstrainedDataManager unconstrained = dataManager.unconstrained();
        ApiUsageRecord row = unconstrained.create(ApiUsageRecord.class);
        row.setToken(unconstrained.getReference(ApiToken.class, request.tokenId()));
        row.setUsername(request.username());
        if (request.applicationId() != null) {
            row.setApplication(unconstrained.getReference(BillingApplication.class, request.applicationId()));
        }
        row.setEndUser(request.applicationId() == null ? null : ApiTokenIdentity.normalizeEndUser(request.endUser()));
        row.setRequestedAt(request.requestedAt());
        row.setEndpoint(request.endpoint());
        String model = request.model();
        row.setModel(model == null || model.length() <= MODEL_MAX_LENGTH ? model : model.substring(0, MODEL_MAX_LENGTH));
        row.setPromptTokens(Math.max(0L, request.promptTokens()));
        row.setCompletionTokens(Math.max(0L, request.completionTokens()));
        row.setUsageReported(request.usageReported());
        row.setStatusCode(request.statusCode());
        row.setDurationMs(Math.max(0L, request.durationMs()));
        row.setStreamed(request.streamed());
        row.setClientCancelled(request.clientCancelled());
        row.setMaxTokensClamped(request.maxTokensClamped());
        row.setLoopAborted(request.loopAborted());
        if (request.upstreamId() != null) {
            row.setUpstream(unconstrained.getReference(UpstreamProvider.class, request.upstreamId()));
        }
        row.setCost(request.cost());
        row.setContentFilterHits(request.filterHits());
        unconstrained.saveWithoutReload(row);
    }
}
