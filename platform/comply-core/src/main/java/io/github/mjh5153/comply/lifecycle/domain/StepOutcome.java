package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"DATA-15", "DATA-26"})
public enum StepOutcome { DONE, NOT_APPLICABLE, NOT_TENANT_DATA, RETAINED }
