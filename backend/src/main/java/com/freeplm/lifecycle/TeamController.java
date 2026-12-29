package com.freeplm.lifecycle;

import com.freeplm.access.CurrentUser;
import com.freeplm.lifecycle.LifecycleService.Phase;
import com.freeplm.lifecycle.TeamMapper.TeamRole;
import com.freeplm.lifecycle.TeamService.TeamView;
import com.freeplm.lifecycle.TeamSubject.Kind;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** kind 為 PRODUCT 或 PROJECT。 */
@RestController
@RequestMapping("/api/teams/{kind}")
class TeamController {

    record AddMember(@NotNull Long userId, @NotNull Long teamRoleId) {
    }

    private final TeamService teams;
    private final LifecycleService lifecycle;

    TeamController(TeamService teams, LifecycleService lifecycle) {
        this.teams = teams;
        this.lifecycle = lifecycle;
    }

    @GetMapping("/roles")
    List<TeamRole> roles(@PathVariable Kind kind) {
        return teams.assignableRoles(kind);
    }

    @GetMapping("/phases")
    List<Phase> phases(@PathVariable Kind kind) {
        return lifecycle.activePhases(kind);
    }

    @GetMapping("/{id}/members")
    TeamView members(@PathVariable Kind kind, @PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return teams.view(TeamSubject.of(kind, id), me);
    }

    @PostMapping("/{id}/members")
    @ResponseStatus(HttpStatus.CREATED)
    void add(@PathVariable Kind kind, @PathVariable long id, @Valid @RequestBody AddMember r,
            @AuthenticationPrincipal CurrentUser me) {
        teams.addMember(TeamSubject.of(kind, id), r.userId(), r.teamRoleId(), me);
    }

    /** 成員離開團隊，保留加入與離開日期。 */
    @PostMapping("/{id}/members/{memberId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@PathVariable Kind kind, @PathVariable long id, @PathVariable long memberId,
            @AuthenticationPrincipal CurrentUser me) {
        teams.removeMember(TeamSubject.of(kind, id), memberId, me);
    }
}
