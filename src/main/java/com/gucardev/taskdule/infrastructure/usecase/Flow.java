package com.gucardev.taskdule.infrastructure.usecase;


public abstract class Flow<R, P> {

    public R execute(P params) {
        throw new UnsupportedOperationException("This method is not implemented. Please override it, or override execute() for no-parameter flows.");
    }

    public R execute() {
        return execute(null);
    }

    public void executeVoid(P params) {
        throw new UnsupportedOperationException("This method is not implemented. Please override it, or override executeVoid() for no-parameter flows.");
    }

    public void executeVoid() {
        executeVoid(null);
    }
}