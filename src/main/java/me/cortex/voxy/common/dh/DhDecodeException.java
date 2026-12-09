package me.cortex.voxy.common.dh;

//Thrown for truncated/malformed distant horizons data, never allowed to escape the network handler
public class DhDecodeException extends Exception {
    private final boolean unsupported;

    public DhDecodeException(String message) {
        this(message, false);
    }

    public DhDecodeException(String message, boolean unsupported) {
        super(message);
        this.unsupported = unsupported;
    }

    //The data is well formed but uses a feature (e.g. a compression mode) this client cannot read
    public boolean isUnsupported() {
        return this.unsupported;
    }
}
