package com.gucardev.taskdule.infrastructure.usecase;


public abstract class UseCase<R, P> {

    public R execute(P params) {
        throw new UnsupportedOperationException("This method is not implemented. Please override it, or override execute() for no-parameter use cases.");
    }

    public R execute() {
        return execute(null);
    }

    public void executeVoid(P params) {
        throw new UnsupportedOperationException("This method is not implemented. Please override it, or override executeVoid() for no-parameter use cases.");
    }

    public void executeVoid() {
        executeVoid(null);
    }
}