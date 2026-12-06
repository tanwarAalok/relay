package com.relay.console;

import com.relay.workflow.Workflow;
import com.relay.workflow.WorkflowService;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/** Server-rendered pages over the same services the REST API uses. */
@Controller
@RequestMapping("/console")
class ConsoleController {

    record WorkflowRow(String id, String name, String description, String status, boolean hasDraft,
                       String trigger, Instant updatedAt) {

        static WorkflowRow from(Workflow w) {
            return new WorkflowRow(w.getId(), w.getName(), w.getDescription(), w.status().name().toLowerCase(),
                    w.hasDraft(), w.latestDefinition().path("trigger").path("type").asString("?"), w.getUpdatedAt());
        }
    }

    private final WorkflowService workflows;

    ConsoleController(WorkflowService workflows) {
        this.workflows = workflows;
    }

    @GetMapping
    String home() {
        return "redirect:/console/workflows";
    }

    @GetMapping("/workflows")
    String workflows(Model model) {
        List<WorkflowRow> rows = workflows.list().stream().map(WorkflowRow::from).toList();
        model.addAttribute("workflows", rows);
        return "console/workflows";
    }
}
