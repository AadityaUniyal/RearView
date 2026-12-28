package io.github.aadityauniyal.rearview.core;

class MemoryPingStoreTest extends PingStoreContract {

    @Override
    protected PingStore open() {
        return new MemoryPingStore();
    }

    @Override
    protected boolean persistent() {
        return false;
    }
}
