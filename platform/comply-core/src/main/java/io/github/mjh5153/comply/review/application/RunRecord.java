package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.MemberRun;

@Implements({"NORM-16"})
public record RunRecord(MemberRun run, boolean succeeded, int recordedUnitCount) {
}
