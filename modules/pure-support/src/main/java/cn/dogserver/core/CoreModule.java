package cn.dogserver.core;

public interface CoreModule {
    String id();

    void enable() throws Exception;

    void disable();

    default void reload() throws Exception {
        this.disable();
        this.enable();
    }
}