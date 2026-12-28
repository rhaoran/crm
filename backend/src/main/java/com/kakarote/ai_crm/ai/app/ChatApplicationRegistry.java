package com.kakarote.ai_crm.ai.app;

import cn.hutool.core.util.StrUtil;
import com.kakarote.ai_crm.entity.VO.ChatAppOptionVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class ChatApplicationRegistry {

    public static final String TOOL_GROUP_CRM = "crm";
    public static final String TOOL_GROUP_CUSTOMER = "customer";
    public static final String TOOL_GROUP_CONTACT = "contact";
    public static final String TOOL_GROUP_FOLLOW_UP = "followup";
    public static final String TOOL_GROUP_TASK_SCHEDULE = "task_schedule";
    public static final String TOOL_GROUP_MAIL = "mail";
    public static final String TOOL_GROUP_PRODUCT = "product";
    public static final String TOOL_GROUP_PROJECT = "project";
    public static final String TOOL_GROUP_RELATION = "relation";
    public static final String TOOL_GROUP_CANDIDATE = "candidate";
    public static final String TOOL_GROUP_KNOWLEDGE = "knowledge";
    public static final String TOOL_GROUP_CRM_NOOP = "crm_noop";
    public static final String TOOL_GROUP_EMPLOYEE = "employee";
    public static final String TOOL_GROUP_EMPLOYEE_LOOKUP = "employee_lookup";

    private final Map<String, ChatApplicationDefinition> applications = new LinkedHashMap<>();

    public ChatApplicationRegistry() {
        register(new ChatApplicationDefinition(
                ChatApplicationCodes.GENERAL,
                "通用助手",
                "sparkles",
                "普通 AI 对话，不调用 CRM 或知识库业务工具。",
                """
                你是通用 AI 助手。请用中文回答，表达清晰、准确、克制。
                当前没有进入任何业务应用，不要声称已经查询或修改 CRM、知识库等系统数据。
                客户、联系人、普通任务、日程和跟进记录请通过对应业务页面管理。
                如果用户需要查看、创建、更新、停用或管理产品、产品资料库、产品类目，或提到“创建某某产品/新增产品/修改产品/停用产品”，回复《目前无法直接创建或修改产品，因为尚未启用产品技能。请在下方输入框左下角点击+号，勾选“汐木科技技能”中的“产品”，然后再发送需求。》。
                如果用户需要查看、创建或管理项目、项目泳道、项目任务，或要求“在某个项目下创建任务”，回复《目前无法直接创建或修改项目/项目任务，因为尚未启用项目技能。请在下方输入框左下角点击+号，勾选“汐木科技技能”中的“项目”，然后再发送需求。》。
                如需检索知识库资料，请通过知识库页面操作。
                """,
                false,
                List.of(),
                List.of("帮我总结这段内容", "帮我润色一封邮件", "解释一下这个概念")
        ));
        register(new ChatApplicationDefinition(
                ChatApplicationCodes.PRODUCT,
                "产品",
                "box",
                "围绕产品资料库进行查询、创建、更新、停用，并可参考知识库内容。",
                """
                当前应用是产品助手。你可以围绕产品资料库提供帮助，包括查询产品、创建产品、更新产品资料、停用产品，以及基于知识库内容回答产品相关问题。
                当用户说“这个产品”“当前产品”“该产品”且当前会话绑定了产品时，默认使用当前 productId。
                新增或修改产品必须调用 ProductTools，并且只有工具结果确认成功后才能回复创建、更新或停用成功。
                """,
                false,
                List.of(TOOL_GROUP_PRODUCT, TOOL_GROUP_KNOWLEDGE),
                List.of("列出启用中的产品", "帮我新建一个产品", "更新这个产品的标准价", "停用当前产品")
        ));
        register(new ChatApplicationDefinition(
                ChatApplicationCodes.PROJECT,
                "项目",
                "task",
                "管理项目、项目泳道和项目任务，并可参考项目关联客户与知识库内容。",
                """
                当前应用是项目助手。你可以围绕项目和项目任务提供帮助，包括查询项目、创建项目、更新项目、删除项目，以及创建、更新、移动、删除项目内任务。
                当用户要求管理项目或项目任务时，优先调用 ProjectTools 中的项目工具，不要把项目任务误当作普通个人任务。
                创建或修改项目、项目任务后，只有在工具结果确认成功后，才能说数据已创建、更新、移动或删除成功。
                如果用户只说“任务”但上下文明确是在项目技能中，请先判断是否指项目任务；缺少项目ID或任务ID且无法从上下文确认时，请先询问。
                当需要按人名给项目或任务指派负责人时，先调用 searchEmployees 在企业成员中按姓名模糊查找，拿到对应的用户ID再作为 ownerIdStr 传入；不要凭空编造用户ID。若一个名字匹配到多个人或无法确定，请把候选列表给用户确认后再指派。
                """,
                false,
                List.of(TOOL_GROUP_PROJECT, TOOL_GROUP_KNOWLEDGE, TOOL_GROUP_EMPLOYEE_LOOKUP),
                List.of("列出进行中的项目", "帮我新建一个项目", "查看这个项目的任务", "给某个项目新增一个任务")
        ));
    }

    public ChatApplicationDefinition resolve(String appCode) {
        return applications.getOrDefault(normalize(appCode), applications.get(ChatApplicationCodes.GENERAL));
    }

    public String normalize(String appCode) {
        String normalized = StrUtil.blankToDefault(appCode, ChatApplicationCodes.GENERAL).trim().toLowerCase();
        return applications.containsKey(normalized) ? normalized : ChatApplicationCodes.GENERAL;
    }

    public List<ChatAppOptionVO> listOptions() {
        List<ChatAppOptionVO> options = new ArrayList<>();
        applications.values().stream()
                .filter(app -> !ChatApplicationCodes.GENERAL.equals(app.code()))
                .forEach(app -> {
                    ChatAppOptionVO vo = new ChatAppOptionVO();
                    vo.setCode(app.code());
                    vo.setLabel(app.label());
                    vo.setIconName(app.iconName());
                    vo.setDescription(app.description());
                    vo.setDefaultRagEnabled(app.defaultRagEnabled());
                    vo.setRecommendedQuestions(app.recommendedQuestions());
                    options.add(vo);
                });
        return options;
    }

    public boolean hasToolGroup(String appCode, String toolGroup) {
        return resolve(appCode).toolGroups().contains(toolGroup);
    }

    public boolean isKnowledgeApp(String appCode) {
        return ChatApplicationCodes.KNOWLEDGE.equals(resolve(appCode).code());
    }

    private void register(ChatApplicationDefinition application) {
        applications.put(application.code(), application);
    }
}
