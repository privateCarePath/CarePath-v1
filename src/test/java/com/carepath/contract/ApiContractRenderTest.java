package com.carepath.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.TreeMap;

import com.carepath.contract.fixture.ThingsApi;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import org.junit.jupiter.api.Test;

/** How {@link ApiContract} writes an API down, on a small fixture (disadvantage #7). */
class ApiContractRenderTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .changeDefaultPropertyInclusion(i -> i.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private static String render() {
        return ApiContract.render(List.of(ThingsApi.class), List.of(ThingsApi.Problem.class), MAPPER,
                new TreeMap<>(java.util.Map.of("THING_GONE", "410")));
    }

    @Test
    void jsonNames_areTheWireNames() {
        String contract = render();
        assertThat(contract).contains("display_name string required").contains("kind_code ThingsApi.ThingKind")
                .doesNotContain("displayName");
    }

    @Test
    void nestedTypes_areDescribedOnce() {
        String contract = render();
        assertThat(contract).contains("parts list<ThingsApi.Part>");
        assertThat(contract.split("\nThingsApi.Part\n  label string", -1)).hasSize(2);
    }

    @Test
    void twoNestedTypesWithOneSimpleName_stayApart() {
        String contract = render();
        assertThat(contract).contains("\nThingsApi.NewThing.Owner\n  name string required\n")
                .contains("\nThingsApi.ThingView.Owner\n  id integer\n");
    }

    @Test
    void theShapeEveryEndpointMayAnswerWith_isDescribed() {
        assertThat(render()).contains("\nThingsApi.Problem\n  code string\n  field_errors map<string,string>\n");
    }

    @Test
    void queryAndPathParameters_areListed() {
        assertThat(render()).contains("path id integer").contains("query q string")
                .contains("query kind ThingsApi.ThingKind required");
    }

    @Test
    void output_isSortedAndStable() {
        String contract = render();
        assertThat(render()).isEqualTo(contract);
        int a = contract.indexOf("GET /api/v1/things\n");
        int b = contract.indexOf("POST /api/v1/things\n");
        int c = contract.indexOf("DELETE /api/v1/things/{id}\n");
        int d = contract.indexOf("GET /api/v1/things/{id}\n");
        assertThat(a).isNotNegative();
        assertThat(List.of(a, b, c, d)).isSorted();
    }

    @Test
    void ignoredFieldsAreAbsent_andEnumValuesAreListed() {
        String contract = render();
        assertThat(contract).doesNotContain("secret").contains("ThingsApi.ThingKind: SMALL, LARGE");
        assertThat(contract.substring(contract.indexOf("## error codes"))).contains("THING_GONE 410");
        assertThat(contract.substring(contract.indexOf("DELETE /api/v1/things/{id}")))
                .startsWith("DELETE /api/v1/things/{id}\n  path id integer\n  response none\n");
    }
}
