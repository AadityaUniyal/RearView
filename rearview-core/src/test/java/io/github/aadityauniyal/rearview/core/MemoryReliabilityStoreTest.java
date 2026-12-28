package io.github.aadityauniyal.rearview.core;

class MemoryReliabilityStoreTest extends ReliabilityStoreContract {

    @Override
    protected ReliabilityStore open() {
        return new MemoryReliabilityStore();
    }

    @Override
    protected boolean persistent() {
        return false;
    }
}
