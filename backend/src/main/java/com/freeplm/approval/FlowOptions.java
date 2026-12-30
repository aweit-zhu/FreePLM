package com.freeplm.approval;

import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.FormFacts.Fact;
import com.freeplm.integration.ProgramClient;
import com.freeplm.integration.ProgramClient.BuiltinProgram;
import com.freeplm.integration.ProgramOutput;
import com.freeplm.integration.ProgramService;
import com.freeplm.integration.ProgramService.Endpoint;
import com.freeplm.lifecycle.TeamService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 設定流程時可以選用的程式、團隊角色與項目特性。 */
@Component
class FlowOptions {

    record Program(String name, List<ProgramOutput> outputs, boolean active) {
    }

    private final ProgramClient client;
    private final ProgramService programs;
    private final TeamService teams;
    private final List<FormFacts> facts;

    FlowOptions(ProgramClient client, ProgramService programs, TeamService teams, ObjectProvider<FormFacts> facts) {
        this.client = client;
        this.programs = programs;
        this.teams = teams;
        this.facts = facts.stream().toList();
    }

    List<BuiltinProgram> builtins() {
        return client.builtins();
    }

    List<Endpoint> endpoints() {
        return programs.endpoints();
    }

    Map<Long, String> roles() {
        return teams.activeRoles();
    }

    /** 程式關卡使用的程式，沒有選擇或不存在時為 null。 */
    Program program(Step step) {
        return program(step.handler(), step.endpointId());
    }

    Program program(String handler, Long endpointId) {
        if (endpointId != null) {
            return endpoints().stream().filter(e -> e.id() == endpointId).findFirst()
                    .map(e -> new Program(e.name(), e.outputs(), e.active())).orElse(null);
        }
        return builtins().stream().filter(p -> p.code().equals(handler)).findFirst()
                .map(p -> new Program(p.label(), p.outputs(), true)).orElse(null);
    }

    List<Fact> facts(String typeCode) {
        return provider(typeCode).map(f -> f.facts(typeCode)).orElse(List.of());
    }

    boolean test(String typeCode, long formId, String key) {
        return provider(typeCode).map(f -> f.test(formId, key)).orElse(false);
    }

    List<JsonNode> items(String typeCode, long formId) {
        return provider(typeCode).map(f -> f.items(formId)).orElse(List.of());
    }

    private Optional<FormFacts> provider(String typeCode) {
        return facts.stream().filter(f -> f.supports(typeCode)).findFirst();
    }
}
