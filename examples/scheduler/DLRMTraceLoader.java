package org.cloudbus.cloudsim.examples.scheduler;

import org.cloudbus.cloudsim.Cloudlet;
import org.cloudbus.cloudsim.UtilizationModel;
import org.cloudbus.cloudsim.UtilizationModelFull;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

public class DLRMTraceLoader {

    private static final int IDX_CPU_REQUEST = 3;
    private static final int IDX_GPU_REQUEST = 5;
    private static final int IDX_MEMORY_REQUEST = 9;
    private static final int IDX_CREATION_TIME = 14;
    private static final int IDX_SCHEDULED_TIME = 15;
    private static final int IDX_DELETION_TIME = 16;

    /**
     * Extended Cloudlet to store RAM and Deadline.
     */
    public static class DLRMCloudlet extends Cloudlet {
        private double submissionDelay;
        private double deadline;
        private long ram; // Stores the RAM required in MB

        public DLRMCloudlet(int cloudletId, long cloudletLength, int pesNumber, 
                            long cloudletFileSize, long cloudletOutputSize, 
                            UtilizationModel utilizationModelCpu, 
                            UtilizationModel utilizationModelRam, 
                            UtilizationModel utilizationModelBw) {
            super(cloudletId, cloudletLength, pesNumber, cloudletFileSize, cloudletOutputSize, 
                  utilizationModelCpu, utilizationModelRam, utilizationModelBw);
        }

        public void setSubmissionDelay(double submissionDelay) { this.submissionDelay = submissionDelay; }
        public double getSubmissionDelay() { return submissionDelay; }
        
        public void setDeadline(double deadline) { this.deadline = deadline; }
        public double getDeadline() { return deadline; }

        public void setRam(long ram) { this.ram = ram; }
        public long getRam() { return ram; }
    }

    public static List<DLRMCloudlet> load(String resourceFileName) {
        List<DLRMCloudlet> cloudlets = new ArrayList<DLRMCloudlet>();
        UtilizationModel utilModelFull = new UtilizationModelFull();

        try {
            InputStream is = DLRMTraceLoader.class.getResourceAsStream("/" + resourceFileName);
            if (is == null) {
                System.err.println("Error: Resource file '" + resourceFileName + "' not found.");
                return cloudlets;
            }

            BufferedReader br = new BufferedReader(new InputStreamReader(is));
            String header = br.readLine(); 

            String line;
            int idCounter = 0;
            
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] parts = line.split(",");
                if (parts.length <= IDX_DELETION_TIME) continue;

                double cpuReq = parseDouble(parts[IDX_CPU_REQUEST], 1.0);
                double memReq = parseDouble(parts[IDX_MEMORY_REQUEST], 1.0); // GB
                double gpuReq = parseDouble(parts[IDX_GPU_REQUEST], 0.0);
                
                double creationMs = parseDouble(parts[IDX_CREATION_TIME], 0.0);
                double scheduledMs = parseDouble(parts[IDX_SCHEDULED_TIME], creationMs);
                double deletionMs = parseDouble(parts[IDX_DELETION_TIME], scheduledMs + 100.0);

                int pes = ResourceMapper.mapCpuToPes(cpuReq);
                long length = ResourceMapper.mapDurationToMI(scheduledMs, deletionMs);
                length += ResourceMapper.gpuPenaltyMI(gpuReq);

                // Convert Memory GB -> MB
                long ramMb = ResourceMapper.mapMemoryToRam(memReq);

                DLRMCloudlet cloudlet = new DLRMCloudlet(
                    idCounter++, length, pes, 300, 300, 
                    utilModelFull, utilModelFull, utilModelFull
                );

                cloudlet.setRam(ramMb); // Store RAM usage
                
                double creationSec = creationMs / 1000.0;
                cloudlet.setSubmissionDelay(creationSec);
                
                double durationSec = (deletionMs - scheduledMs) / 1000.0;
                cloudlet.setDeadline(creationSec + (durationSec * 1.5)); 

                cloudlets.add(cloudlet);
            }
            br.close();

        } catch (Exception ex) {
            ex.printStackTrace();
        }
        System.out.println("Loaded " + cloudlets.size() + " cloudlets.");
        return cloudlets;
    }

    private static double parseDouble(String s, double fallback) {
        try { return (s == null || s.trim().isEmpty()) ? fallback : Double.parseDouble(s.trim()); } 
        catch (Exception ex) { return fallback; }
    }
}