package com.mountain.for_mountain.domain.lineworks.client;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.http.MediaType;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class LineWorksDirectoryClientTest {
    @Test
    void parsesPrimaryOrganizationAndTeamInsteadOfFirstEntry() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
                {"userId":"u1","email":"user@example.com","userName":{"lastName":"山田","firstName":"太郎"},
                 "organizations":[{"primary":false,"orgUnits":[{"orgUnitId":"wrong"}]},
                   {"primary":true,"orgUnits":[{"orgUnitId":"secondary"},
                     {"orgUnitId":"primary","primary":true,"positionName":"部長"}]}]}
                """);
        com.mountain.for_mountain.domain.lineworks.model.LineWorksUser user =
                ReflectionTestUtils.invokeMethod(new LineWorksDirectoryClient(), "toUser", json);
        assertThat(user.orgUnitId()).isEqualTo("primary");
        assertThat(user.position()).isEqualTo("部長");
        assertThat(user.name()).isEqualTo("山田太郎");
    }

    @Test
    void readsEveryMembershipPageAndEncodesCursor() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new LineWorksDirectoryClient();
        ReflectionTestUtils.setField(client, "apiClient", builder.build());
        ReflectionTestUtils.setField(client, "apiBaseUrl", "https://example.com");
        ReflectionTestUtils.setField(client, "accessToken", "test-token");
        ReflectionTestUtils.setField(client, "accessTokenExpiresAt", Instant.now().plusSeconds(3600));
        server.expect(requestTo("https://example.com/orgunits/team/members"))
                .andRespond(withSuccess("""
                    {"members":[{"userId":"u1","isManager":false}],"responseMetaData":{"nextCursor":"a+b/="}}
                    """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://example.com/orgunits/team/members?cursor=a%2Bb%2F%3D"))
                .andRespond(withSuccess("""
                    {"members":[{"userId":"u2","isManager":true}],"responseMetaData":{}}
                    """, MediaType.APPLICATION_JSON));
        var members = client.getOrgUnitMembers("team");
        assertThat(members).extracting(member -> member.id()).containsExactly("u1", "u2");
        assertThat(members.get(1).manager()).isTrue();
        server.verify();
    }
}
