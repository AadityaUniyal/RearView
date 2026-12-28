package io.github.aadityauniyal.rearview.admin;

import io.github.aadityauniyal.rearview.feed.Secret;
import java.io.IOException;
import java.util.Optional;

/** Where feed keys are kept, apart from the rest of each feed, so nothing that shows a feed can show its key. */
public interface FeedKeys {

    Optional<Secret> get(String feedId) throws IOException;

    void put(String feedId, Secret key) throws IOException;

    void remove(String feedId) throws IOException;

    /** A key that cannot be kept, as the server has no master key to seal it with. */
    final class UnavailableException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public UnavailableException(String message) {
            super(message);
        }
    }

    /** For a server with a store but no master key: no key is kept, so a feed that needs one waits. */
    FeedKeys WITHOUT_MASTER_KEY = new FeedKeys() {
        @Override
        public Optional<Secret> get(String feedId) {
            return Optional.empty();
        }

        @Override
        public void put(String feedId, Secret key) {
            throw new UnavailableException("this server has no master key (" + MasterKey.VARIABLE + "), so it "
                    + "cannot keep feed keys; feeds that need none can still be added");
        }

        @Override
        public void remove(String feedId) {
        }
    };
}
