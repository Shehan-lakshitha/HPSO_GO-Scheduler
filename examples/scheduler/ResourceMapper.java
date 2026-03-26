package org.cloudbus.cloudsim.examples.scheduler;

/**
 * ResourceMapper
 * Handles conversion from Dataset Units (Milliseconds) to CloudSim Units (Seconds, MIPS).
 */
public class ResourceMapper {

    // Define the baseline speed of a single CPU core (MIPS)
    // If a task takes 1 second on this CPU, its length is 1000 MI.
    private static final double BASELINE_MIPS = 1000.0;

    /** * Convert CPU request to number of CloudSim PEs (Processing Elements).
     */
    public static int mapCpuToPes(double cpuRequest) {
        // Ensure at least 1 PE, otherwise round to nearest integer
        return (int) Math.max(1, Math.round(cpuRequest)); 
    }

    /** * Convert memory request (GB) to RAM (MB).
     */
    public static long mapMemoryToRam(double memRequestGB) {
        return (long) Math.max(512, memRequestGB * 1024); 
    }

    /** * Convert DLRM timestamps (MS) into Cloudlet length (MI).
     * 1. Convert MS -> Seconds
     * 2. Seconds * MIPS = Total Instructions (MI)
     */
    public static long mapDurationToMI(double startMs, double endMs) {
        // Calculate duration in Milliseconds
        double durationMs = Math.max(1.0, endMs - startMs);
        
        // Convert to Seconds
        double durationSec = durationMs / 1000.0;
        
        // Convert to Million Instructions
        return (long) (durationSec * BASELINE_MIPS);
    }

    /** * Convert GPU request → CPU penalty (MI).
     * Adjusted to be proportional to the new time scale.
     */
    public static long gpuPenaltyMI(double gpuRequest) {
        // Arbitrary penalty: 1 GPU unit adds ~0.5 seconds of work (500 MI)
        return (long) (gpuRequest * 500.0);
    }
}