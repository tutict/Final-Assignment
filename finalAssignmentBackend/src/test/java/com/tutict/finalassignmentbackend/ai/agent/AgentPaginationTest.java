package com.tutict.finalassignmentbackend.ai.agent;

import com.tutict.finalassignmentbackend.ai.agent.tools.QueryAppealsAdminTool;
import com.tutict.finalassignmentbackend.ai.prompt.AiAgentRole;
import com.tutict.finalassignmentbackend.service.appeal.AppealRecordService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AgentPaginationTest {
    private final AgentToolContext admin = new AgentToolContext(null, AiAgentRole.ADMIN,
            "session", "admin", 1L, null, false, null);

    @Test
    void omittedPageDefaultsToFirstPageInSchemaAndQuery() {
        assertThat(AgentArgs.page(Map.of())).isEqualTo(1);
        Map<?, ?> properties = (Map<?, ?>) AgentDrafts.schema().get("properties");
        assertThat((Map<String, Object>) properties.get("page"))
                .containsEntry("minimum", 1).containsEntry("default", 1);
        AppealRecordService service = mock(AppealRecordService.class);
        new QueryAppealsAdminTool(service).execute(admin, Map.of());
        verify(service).searchByProcessStatus("Unprocessed", 1, 10);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1, 2})
    void queryBranchesUseOneBasedPages(int page) {
        AppealRecordService service = mock(AppealRecordService.class);
        QueryAppealsAdminTool tool = new QueryAppealsAdminTool(service);
        tool.execute(admin, Map.of("driverId", 7, "page", page));
        tool.execute(admin, Map.of("query", "APPEAL", "page", page));
        verify(service).findByDriverId(7L, Math.max(1, page), 10);
        verify(service).searchByAppealNumberFuzzy("APPEAL", Math.max(1, page), 10);
    }
}
