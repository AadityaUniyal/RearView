package io.github.aadityauniyal.rearview.core;

class MemoryPingStoreTest extends PingStoreContract {

    @Override
    PingStore open() {
        return new MemoryPingStore();
    }

    @Override
    boolean persistent() {
        return false;
    }
}
