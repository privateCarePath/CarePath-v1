package com.carepath.support;

import java.util.HashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Visits through the API, for the visit tests. */
public final class VisitFixtures {

    private final MockMvc mockMvc;
    private final ObjectMapper mapper;

    public VisitFixtures(MockMvc mockMvc, ObjectMapper mapper) {
        this.mockMvc = mockMvc;
        this.mapper = mapper;
    }

    /** Records a visit with this diagnosis and returns its id. */
    public long record(RequestPostProcessor doctor, long patientId, String diagnosis) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("diagnosis", diagnosis);
        String json = post(doctor, "/api/v1/patients/" + patientId + "/visits", body)
                .andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(json).path("id").asLong();
        if (id == 0) {
            throw new IllegalStateException("Recording a visit failed: " + json);
        }
        return id;
    }

    public ResultActions post(RequestPostProcessor auth, String path, Map<String, Object> body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(path).with(auth)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    public ResultActions get(RequestPostProcessor auth, String path) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(path).with(auth));
    }
}
