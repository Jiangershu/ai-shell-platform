package com.example.aishell.task;

import com.example.aishell.auth.UserContext;
import com.example.aishell.common.PageResponse;
import com.example.aishell.record.RecordService;
import com.example.aishell.task.dto.TaskView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskQueryService taskQueryService;
    private final RecordService recordService;

    public TaskController(TaskQueryService taskQueryService, RecordService recordService) {
        this.taskQueryService = taskQueryService;
        this.recordService = recordService;
    }

    @GetMapping
    public PageResponse<TaskView> list(@RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "10") int size) {
        return taskQueryService.list(UserContext.require(), page, size);
    }

    @GetMapping("/{id}")
    public TaskView get(@PathVariable("id") Long id) {
        return taskQueryService.get(UserContext.require(), id);
    }

    /** 删除整个任务：任务描述与所有产物一起移入回收站，文件暂不清理。 */
    @PostMapping("/{id}/trash")
    public void moveToTrash(@PathVariable("id") Long id) {
        recordService.moveTaskToTrash(UserContext.require(), id);
    }
}
