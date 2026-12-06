package com.relay.console;

import com.relay.common.BadRequestException;
import com.relay.common.ConflictException;
import com.relay.common.NotFoundException;
import com.relay.run.Run;
import com.relay.run.RunResponse;
import com.relay.run.RunService;
import com.relay.run.RunStatus;
import com.relay.workflow.Workflow;
import com.relay.workflow.WorkflowService;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Server-rendered pages over the same services the REST API uses. Actions are plain forms
 * (post, then redirect); htmx only refreshes the trace of a run that is still going.
 */
@Controller
@RequestMapping("/console")
class ConsoleController {

    record WorkflowRow(String id, String name, String description, String status, boolean hasDraft,
                       String trigger, boolean runnable, Instant updatedAt) {

        static WorkflowRow from(Workflow w) {
            String trigger = w.latestDefinition().path("trigger").path("type").asString("?");
            return new WorkflowRow(w.getId(), w.getName(), w.getDescription(), w.status().name().toLowerCase(),
                    w.hasDraft(), trigger, w.publishedDefinition().isPresent() && trigger.equals("manual"),
                    w.getUpdatedAt());
        }
    }

    record RunRow(String id, String workflowId, String status, String trigger, String currentNodeId,
                  int stepsExecuted, Instant createdAt, Instant finishedAt) {

        static RunRow from(Run r) {
            return new RunRow(r.getId(), r.getWorkflowId(), ConsoleController.status(r.getStatus()), r.getTrigger().name().toLowerCase(),
                    r.getCurrentNodeId(), r.getStepsExecuted(), r.getCreatedAt(), r.getFinishedAt());
        }
    }

    private final WorkflowService workflows;
    private final RunService runs;
    private final JsonMapper json;

    ConsoleController(WorkflowService workflows, RunService runs, JsonMapper json) {
        this.workflows = workflows;
        this.runs = runs;
        this.json = json;
    }

    @GetMapping
    String home() {
        return "redirect:/console/runs";
    }

    @GetMapping("/workflows")
    String workflows(Model model) {
        model.addAttribute("workflows", workflows.list().stream().map(WorkflowRow::from).toList());
        return "console/workflows";
    }

    @PostMapping("/workflows/{id}/run")
    String run(@PathVariable String id, @RequestParam(defaultValue = "{}") String input, RedirectAttributes flash) {
        try {
            Run run = runs.triggerManually(id, json.readTree(input));
            return "redirect:/console/runs/" + run.getId();
        } catch (JacksonException e) {
            flash.addFlashAttribute("error", "The input for " + id + " is not valid JSON.");
        } catch (BadRequestException | ConflictException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/console/workflows";
    }

    @GetMapping("/runs")
    String runs(Model model) {
        List<RunRow> rows = runs.recent().stream().map(RunRow::from).toList();
        model.addAttribute("runs", rows);
        return "console/runs";
    }

    @GetMapping("/runs/{id}")
    String run(@PathVariable String id, Model model) {
        addRun(id, model);
        return "console/run";
    }

    /** Just the trace section, polled by htmx while the run is still going. */
    @GetMapping("/runs/{id}/trace")
    String trace(@PathVariable String id, Model model) {
        addRun(id, model);
        return "console/run :: trace";
    }

    @PostMapping("/runs/{id}/cancel")
    String cancel(@PathVariable String id, RedirectAttributes flash) {
        try {
            RunStatus after = runs.cancel(id);
            flash.addFlashAttribute("notice", after == RunStatus.CANCELLED
                    ? "Run cancelled."
                    : "Cancel requested: the run stops before its next node.");
        } catch (ConflictException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/console/runs/" + id;
    }

    @ExceptionHandler(NotFoundException.class)
    String notFound(NotFoundException e, Model model, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        model.addAttribute("message", e.getMessage());
        return "console/error";
    }

    private void addRun(String id, Model model) {
        RunResponse run = runs.view(id);
        model.addAttribute("run", run);
        model.addAttribute("status", status(run.status()));
        model.addAttribute("live", !run.status().isTerminal() && run.status() != RunStatus.WAITING_APPROVAL);
    }

    static String status(RunStatus status) {
        return status.name().toLowerCase();
    }
}
