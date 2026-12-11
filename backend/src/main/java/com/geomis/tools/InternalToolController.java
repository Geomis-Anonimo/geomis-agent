package com.geomis.tools;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Chamado só pelo runtime do agente (X-Agent-Token, ver AgentTokenFilter).
 * O agente nunca recebe URL nem credencial de MCP: ele pede ao backend, que decide.
 */
@RestController
@RequestMapping("/internal/tools")
public class InternalToolController {

    public record ExecuteRequest(String runId, String tool, Map<String, Object> args) {}

    public record ExecuteResponse(String text, String status, boolean isError) {}

    private final ToolGateway gateway;

    public InternalToolController(ToolGateway gateway) {
        this.gateway = gateway;
    }

    @PostMapping("/execute")
    public ExecuteResponse execute(@RequestBody ExecuteRequest req) {
        if (req == null || req.runId() == null || req.tool() == null
                || req.runId().length() > 100 || !req.tool().matches("^[A-Za-z0-9_-]{1,100}$")) {
            return new ExecuteResponse("Pedido inválido.", "error", true);
        }
        ToolGateway.Outcome o = gateway.execute(req.runId(), req.tool(), req.args());
        return new ExecuteResponse(o.text(), o.status(), o.isError());
    }
}
