package com.kakarote.ai_crm.ai.app;

import com.kakarote.ai_crm.entity.VO.ChatAppOptionVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatApplicationRegistryTest {

    private final ChatApplicationRegistry registry = new ChatApplicationRegistry();

    @Test
    void onlyProductAndProjectAreSelectable() {
        assertThat(registry.listOptions()).extracting(ChatAppOptionVO::getCode)
                .containsExactly("product", "project");
    }

    @Test
    void removedSkillsFallBackToPlainChatWithoutBusinessTools() {
        for (String code : List.of("crm", "knowledge", "address_book", "relation", "hr")) {
            assertThat(registry.normalize(code)).as(code).isEqualTo("general");
            assertThat(registry.resolve(code).toolGroups()).as(code).isEmpty();
        }
    }

    @Test
    void productAndProjectKeepTheirTools() {
        assertThat(registry.resolve("product").toolGroups()).contains(ChatApplicationRegistry.TOOL_GROUP_PRODUCT);
        assertThat(registry.resolve("project").toolGroups()).contains(ChatApplicationRegistry.TOOL_GROUP_PROJECT);
    }
}
