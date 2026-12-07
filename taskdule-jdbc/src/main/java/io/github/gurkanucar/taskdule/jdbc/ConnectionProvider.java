package io.github.gurkanucar.taskdule.jdbc;

/**
 * Supplies connections to the JDBC store.
 *
 * <p>Implementations decide how jobs relate to application transactions: the Spring
 * implementation reuses the connection of the current transaction, so a job created inside a
 * transaction is committed or rolled back with it.
 *
 * <p>The store never commits or rolls back itself. When the connection is not part of an outer
 * transaction and auto-commit is off, the provider must commit after the callback.
 */
public interface ConnectionProvider {

    /** @throws io.github.gurkanucar.taskdule.core.storage.StorageException on SQL errors */
    <T> T execute(ConnectionCallback<T> callback);
}
