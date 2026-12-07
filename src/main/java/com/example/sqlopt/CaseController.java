package com.example.sqlopt;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api")
public class CaseController {

    private final QueryCases cases;
    private final CaseRunner runner;

    public CaseController(QueryCases cases, CaseRunner runner) {
        this.cases = cases;
        this.runner = runner;
    }

    @GetMapping("/cases")
    public List<QueryCase> list() {
        return cases.all();
    }

    @GetMapping("/cases/{id}/{variant}")
    public CaseRunner.RunResult run(@PathVariable String id, @PathVariable String variant) {
        return runner.run(id, variant);
    }

    @GetMapping(value = "/cases/{id}/{variant}/explain", produces = "text/plain")
    public String explain(@PathVariable String id, @PathVariable String variant) {
        return String.join("\n", runner.explain(id, variant)) + "\n";
    }

    @GetMapping("/benchmark")
    public List<CaseRunner.BenchmarkRow> benchmark(@RequestParam(defaultValue = "5") int runs) {
        if (runs < 1 || runs > 50) {
            throw new IllegalArgumentException("runs must be between 1 and 50");
        }
        return runner.benchmark(runs);
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
