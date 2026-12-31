package br.com.discstrike.lobby.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.discstrike.auth.infrastructure.TestSession;
import br.com.discstrike.player.application.PlayerService;
import br.com.discstrike.player.domain.ExternalIdentity;
import br.com.discstrike.shared.ServerIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@ServerIntegrationTest
class RoomApiIT {

    private static final String ROOMS = "/api/v1/rooms";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private PlayerService players;
    @Autowired
    private JdbcTemplate jdbc;

    private UUID owner;
    private UUID guest;
    private UUID stranger;

    @BeforeEach
    void createPlayers() {
        owner = newPlayer("Ana");
        guest = newPlayer("Bia");
        stranger = newPlayer("Caio");
    }

    @Test
    void twoPlayersMeetInAPublicRoom() throws Exception {
        String room = create("PUBLIC");
        String listed = "$.items[*].id";
        send(guest, get(ROOMS + "?size=50")).andExpect(status().isOk())
                .andExpect(jsonPath(listed).value(hasItem(room)));

        send(guest, post(path(room, "/join"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.members[1].displayName").value("Bia"))
                .andExpect(jsonPath("$.members[1].seat").value(2));
        send(owner, ready(room, "true")).andExpect(status().isOk());
        send(guest, ready(room, "true")).andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].ready").value(true))
                .andExpect(jsonPath("$.members[1].ready").value(true))
                .andExpect(jsonPath("$.version").value(3));

        send(stranger, get(ROOMS + "?size=50")).andExpect(jsonPath(listed).value(not(hasItem(room))));
        send(stranger, post(path(room, "/join"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROOM_FULL"));
    }

    @Test
    void theInviteIsShownOnceAndStoredAsAHash() throws Exception {
        String created = body(send(owner, createRequest("PRIVATE")).andExpect(status().isCreated()));
        String room = JsonPath.read(created, "$.id");
        String code = JsonPath.read(created, "$.inviteCode");

        assertThat(code).hasSize(22);
        assertThat(jdbc.queryForObject("select invite_code_hash = sha256(?::bytea) from room where id = ?::uuid",
                Boolean.class, code, room)).isTrue();
        send(owner, get(path(room, ""))).andExpect(jsonPath("$.inviteCode").doesNotExist())
                .andExpect(jsonPath("$.inviteExpiresAt").exists());

        String joined = body(send(guest, join(room, code)).andExpect(status().isOk()));
        assertThat(joined).doesNotContain("invite");
    }

    @Test
    void aPrivateRoomIsIndistinguishableFromAMissingOne() throws Exception {
        String room = create("PRIVATE");
        String missing = UUID.randomUUID().toString();

        send(stranger, get(ROOMS + "?size=50")).andExpect(jsonPath("$.items[*].id").value(not(hasItem(room))));
        for (String target : new String[] {room, missing}) {
            assertNotFound(get(path(target, "")));
            assertNotFound(post(path(target, "/join")));
            assertNotFound(join(target, "wrong"));
            assertNotFound(ready(target, "true"));
            assertNotFound(post(path(target, "/invite")));
            assertNotFound(delete(path(target, "/members/me")));
        }
        assertThat(jdbc.queryForObject("select count(*) from room_member where room_id = ?::uuid", Integer.class,
                room)).isEqualTo(1);
    }

    @Test
    void anExpiredInviteIsRefused() throws Exception {
        String created = body(send(owner, createRequest("PRIVATE")));
        String room = JsonPath.read(created, "$.id");
        jdbc.update("update room set invite_expires_at = now() where id = ?::uuid", room);

        send(guest, join(room, JsonPath.read(created, "$.inviteCode"))).andExpect(status().isNotFound());
    }

    @Test
    void onlyTheOwnerRenewsTheInvite() throws Exception {
        String created = body(send(owner, createRequest("PRIVATE")));
        String room = JsonPath.read(created, "$.id");
        String oldCode = JsonPath.read(created, "$.inviteCode");
        String newCode = JsonPath.read(body(send(owner, post(path(room, "/invite"))).andExpect(status().isOk())),
                "$.inviteCode");

        send(guest, join(room, oldCode)).andExpect(status().isNotFound());
        send(guest, join(room, newCode)).andExpect(status().isOk());
        send(guest, post(path(room, "/invite"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_ROOM_OWNER"));
    }

    @Test
    void outsidersCannotActInAPublicRoom() throws Exception {
        String room = create("PUBLIC");

        send(stranger, ready(room, "true")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_A_ROOM_MEMBER"));
        send(stranger, delete(path(room, "/members/me"))).andExpect(status().isForbidden());
        send(stranger, post(path(room, "/invite"))).andExpect(status().isForbidden());
        send(owner, post(path(room, "/invite"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROOM_NOT_PRIVATE"));
    }

    @Test
    void aPlayerStaysInOneRoomAndIsToldWhichOne() throws Exception {
        String current = create("PUBLIC");
        send(guest, createRequest("PUBLIC")).andExpect(status().isCreated());
        String other = JsonPath.read(body(send(stranger, createRequest("PUBLIC"))), "$.id");

        send(owner, createRequest("PUBLIC")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"))
                .andExpect(jsonPath("$.roomId").value(current));
        send(owner, post(path(other, "/join"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.roomId").value(current));
    }

    @Test
    void leavingHandsTheRoomOverAndThenClosesIt() throws Exception {
        String room = create("PUBLIC");
        send(guest, post(path(room, "/join"))).andExpect(status().isOk());

        send(owner, delete(path(room, "/members/me"))).andExpect(status().isNoContent());
        send(guest, get(path(room, ""))).andExpect(jsonPath("$.ownerPlayerId").value(guest.toString()))
                .andExpect(jsonPath("$.members.length()").value(1));
        send(guest, delete(path(room, "/members/me"))).andExpect(status().isNoContent());
        send(guest, get(path(room, ""))).andExpect(status().isNotFound());

        send(guest, createRequest("PUBLIC")).andExpect(status().isCreated());
    }

    @Test
    void aRoomInMatchCannotBeChanged() throws Exception {
        String room = create("PUBLIC");
        jdbc.update("update room set status = 'IN_MATCH' where id = ?::uuid", room);

        send(owner, ready(room, "true")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROOM_IN_MATCH"));
        send(owner, delete(path(room, "/members/me"))).andExpect(status().isConflict());
    }

    @Test
    void changesNeedTheCsrfToken() throws Exception {
        mockMvc.perform(createRequest("PUBLIC").with(TestSession.of(owner))).andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("select count(*) from room where owner_player_id = ?", Integer.class, owner))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "{\"name\":\"\",\"visibility\":\"PUBLIC\",\"mode\":\"SINGLE\"}                    | INVALID_PARAMETER",
        "{\"name\":\"Sala\",\"visibility\":\"SECRET\",\"mode\":\"SINGLE\"}                | MALFORMED_REQUEST",
        "{\"name\":\"Sala\",\"mode\":\"SINGLE\"}                                          | MALFORMED_REQUEST",
        "{\"name\":\"Sala\",\"visibility\":\"PUBLIC\",\"mode\":\"DOUBLES\"}               | MALFORMED_REQUEST",
        "{\"name\":\"Sala\",\"visibility\":\"PUBLIC\",\"mode\":\"SINGLE\",\"owner\":\"x\"} | MALFORMED_REQUEST",
    })
    void refusesAnInvalidRoom(String body, String code) throws Exception {
        send(owner, post(ROOMS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(code));
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=0", "?size=51", "?page=-1", "?page=1001", "?page=x"})
    void refusesInvalidPaging(String query) throws Exception {
        send(owner, get(ROOMS + query)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void readinessMustBeInformed() throws Exception {
        send(owner, ready(create("PUBLIC"), "null")).andExpect(status().isBadRequest());
    }

    private String create(String visibility) throws Exception {
        return JsonPath.read(body(send(owner, createRequest(visibility)).andExpect(status().isCreated())
                .andExpect(header().exists("Location"))), "$.id");
    }

    private static MockHttpServletRequestBuilder createRequest(String visibility) {
        return post(ROOMS).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Sala\",\"visibility\":\"%s\",\"mode\":\"SINGLE\"}".formatted(visibility));
    }

    private static MockHttpServletRequestBuilder join(String room, String code) {
        return post(path(room, "/join")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"inviteCode\":\"%s\"}".formatted(code));
    }

    private static MockHttpServletRequestBuilder ready(String room, String value) {
        return put(path(room, "/ready")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ready\":%s}".formatted(value));
    }

    private static String path(String room, String action) {
        return ROOMS + "/" + room + action;
    }

    private void assertNotFound(MockHttpServletRequestBuilder request) throws Exception {
        send(stranger, request).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
    }

    private ResultActions send(UUID player, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(TestSession.of(player)).with(csrf()));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private UUID newPlayer(String name) {
        return players.signIn(new ExternalIdentity("issuer", UUID.randomUUID().toString()), name).id();
    }
}
