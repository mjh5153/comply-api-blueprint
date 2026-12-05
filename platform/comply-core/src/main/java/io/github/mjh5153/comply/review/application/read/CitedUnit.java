package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;

/** A cited locator and the draft run's stored unit for it; kind and bodyJson are null when the run has no such unit. */
@Implements({"RGW-API-04"})
public record CitedUnit(String locator, String kind, String bodyJson) {
}
