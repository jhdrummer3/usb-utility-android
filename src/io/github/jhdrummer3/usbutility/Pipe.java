package io.github.jhdrummer3.usbutility;

/** The two USB pipes of a drive. The tests put a pretend drive behind this. */
interface Pipe {
    /** Send bytes to the drive. Returns how many went, or below 0 if it failed. */
    int out(byte[] b, int off, int len);
    /** Receive bytes from the drive. Returns how many came, or below 0 if it failed. */
    int in(byte[] b, int off, int len);
    /** Un-stick a pipe the drive has refused on. */
    void clearHalt(boolean in);
    /** Put the drive's command handling back to the start. */
    void reset();
}
