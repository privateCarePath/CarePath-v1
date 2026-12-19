package com.carepath.contract.fixture;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * A fixture API for {@code ApiContractRenderTest}. Deliberately not a {@code @RestController}:
 * component scanning in the integration tests must never register it as a real endpoint.
 */
@RequestMapping("/api/v1/things")
public class ThingsApi {

    public enum ThingKind { SMALL, LARGE }

    public record NewThing(@NotBlank String displayName, @JsonProperty("kind_code") ThingKind kind, String note,
                           Owner owner) {

        /** Shares its simple name with {@link ThingView.Owner}: the contract must keep them apart. */
        public record Owner(@NotBlank String name) {
        }
    }

    /** Like the app's ErrorResponse: no endpoint returns it by type, every endpoint may answer with it. */
    public record Problem(String code, java.util.Map<String, String> fieldErrors) {
    }

    public record Part(String label) {
    }

    public record ThingView(long id, String displayName, List<Part> parts, @JsonIgnore String secret, Owner owner) {

        public record Owner(long id) {
        }
    }

    @PostMapping
    public ResponseEntity<ThingView> create(@Valid @RequestBody NewThing request) {
        return null;
    }

    @GetMapping("/{id}")
    public ThingView one(@PathVariable("id") long id) {
        return null;
    }

    @GetMapping
    public List<ThingView> find(@RequestParam(name = "q", required = false) String q,
                                @RequestParam(name = "kind") ThingKind kind) {
        return null;
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> remove(@PathVariable("id") long id) {
        return null;
    }
}
