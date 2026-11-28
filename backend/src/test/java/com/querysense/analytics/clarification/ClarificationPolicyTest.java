package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.querysense.analytics.clarification.ClarificationResolution.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ClarificationPolicyTest {
    private final ClarificationPolicy policy = new ClarificationPolicy(4, 100);
    private final Ambiguity metric = new Ambiguity(AmbiguityType.METRIC, Field.METRIC, List.of());

    @Test
    void choosesQuestionCompletionUnsupportedAndExhaustion() {
        assertThat(policy.decide(false, List.of(metric), 3)).isEqualTo(QUESTION);
        assertThat(policy.decide(false, List.of(metric), 4)).isEqualTo(EXHAUSTED);
        assertThat(policy.decide(false, List.of(), 4)).isEqualTo(COMPLETE);
        assertThat(policy.decide(true, List.of(), 0)).isEqualTo(UNSUPPORTED);
        assertThatIllegalArgumentException().isThrownBy(() -> new ClarificationPolicy(5, 100));
        assertThatIllegalArgumentException().isThrownBy(() -> new ClarificationPolicy(0, 100));
    }

    @Test
    void defaultsOnlyMissingListAndRankingLimitsAndRespectsConfiguredCap() {
        assertThat(policy.defaultLimit(intent(QueryOperation.LIST, null))).isEqualTo(50);
        assertThat(policy.defaultLimit(intent(QueryOperation.RANKING, null))).isEqualTo(50);
        assertThat(policy.defaultLimit(intent(QueryOperation.AGGREGATION, null))).isNull();
        assertThat(policy.defaultLimit(intent(QueryOperation.LIST, 10))).isNull();
        assertThat(new ClarificationPolicy(1, 7).defaultLimit(intent(QueryOperation.LIST, null))).isEqualTo(7);
    }

    @Test
    void prioritizesMetricBeforeFilterAndProducesStableOrder() {
        var filter = new Ambiguity(AmbiguityType.FILTER, Field.FILTER, List.of());
        assertThat(List.of(filter, metric).stream().sorted(policy.priority()).toList()).containsExactly(metric, filter);
    }

    private static QueryIntent intent(QueryOperation operation, Integer limit) {
        return new QueryIntent(operation, null, null, List.of(), List.of(), null, null, null, limit);
    }
}
