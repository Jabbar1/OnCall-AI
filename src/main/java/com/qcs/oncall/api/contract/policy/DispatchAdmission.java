package com.qcs.oncall.api.contract.policy;

import java.util.function.Supplier;

/** Orders a complete mock dispatch against changes to its policy and grants. */
public interface DispatchAdmission {
    <T> T run(Supplier<T> action);
}
