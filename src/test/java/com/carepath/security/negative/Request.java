package com.carepath.security.negative;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.carepath.support.StaffFixtures.Member;

/**
 * What a valid call of an endpoint sends: the ids in its path, its query and its body.
 * {@code by} is set when only one member of the clinic can make this call.
 */
record Request(List<Object> ids, Map<String, Object> query, Map<String, Object> body, Member by) {

    static Request plain() {
        return new Request(List.of(), Map.of(), null, null);
    }

    static Request to(long id) {
        return new Request(List.of(id), Map.of(), null, null);
    }

    Request asking(String name, Object value) {
        Map<String, Object> asked = new HashMap<>(query);
        asked.put(name, value);
        return new Request(ids, asked, body, by);
    }

    Request with(Map<String, Object> json) {
        return new Request(ids, query, json, by);
    }

    Request by(Member member) {
        return new Request(ids, query, body, member);
    }
}
