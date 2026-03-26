package org.cloudbus.cloudsim.examples.scheduler;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedList;
import java.util.List;

import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.provisioners.*;

/**
 * FCFS Scheduler Example (Standardized - HPC Mode).
 * Matches the hardware configuration of HPSO-GO for consistent comparison.
 */
public class FCFSScheduler {

    // --- HARDWARE CONFIGURATION (HPC / BARE METAL) ---
    // 120 Hosts to handle volume (Matches HPSO-GO)
    private static final int TOTAL_HOSTS = 120; 
    
    // Modern Server Specs (64 Cores, 256GB RAM)
    private static final int TOTAL_PES_PER_HOST = 64; 
    private static final int HOST_RAM_MB = 256000;
    private static final int MIPS_PER_PE = 2000;

    // VM CONFIGURATION: 1 Giant VM per Host (Bare Metal)
    // This ensures NO task is rejected due to lack of cores/RAM.
    private static final int VMS_PER_HOST = 1;
    private static final int PES_PER_VM = 64;
    private static final int RAM_PER_VM = 256000;

    // --- PRICING ($0.04/hour) ---
    private static final double COST_PER_SEC = 0.00001; 
    private static final double COST_PER_MEM = 0.001;     
    private static final double COST_PER_STORAGE = 0.001; 
    private static final double COST_PER_BW = 0.0;        

    private static final double HOST_IDLE_POWER_WATTS = 180; 
    private static final double HOST_MAX_POWER_WATTS = 400;

    public static void main(String[] args) {
        Log.printLine("Starting FCFS Simulation (120 Hosts - HPC Mode)...");

        try {
            int num_user = 1;
            Calendar calendar = Calendar.getInstance();
            CloudSim.init(num_user, calendar, false);

            Datacenter datacenter0 = createDatacenter("Datacenter_0");
            DatacenterBroker broker = createBroker();
            int brokerId = broker.getId();

            // Create VMs (1 per Host, Full Capacity)
            List<Vm> vms = new ArrayList<Vm>();
            int totalVms = TOTAL_HOSTS * VMS_PER_HOST;
            
            for (int i = 0; i < totalVms; i++) {
                // Using SpaceShared for strict FCFS Queueing behavior
                Vm vm = new Vm(i, brokerId, MIPS_PER_PE, PES_PER_VM, RAM_PER_VM, 10000, 100000, "Xen", new CloudletSchedulerSpaceShared());
                vms.add(vm);
            }
            broker.submitVmList(vms);

            List<DLRMTraceLoader.DLRMCloudlet> cloudlets = DLRMTraceLoader.load("disaggregated_DLRM_trace.csv");
            for (Cloudlet c : cloudlets) c.setUserId(brokerId);
            broker.submitCloudletList(cloudlets);

            CloudSim.startSimulation();
            CloudSim.stopSimulation();

            printMetrics(broker.getCloudletReceivedList());

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static Datacenter createDatacenter(String name) {
        List<Host> hostList = new ArrayList<Host>();
        for (int i = 0; i < TOTAL_HOSTS; i++) {
            // Heterogeneous Hosts: First 30% are "Ultra High Performance" (3000 MIPS)
            // Rest are Standard (2000 MIPS) - Matches HPSO-GO logic
            int mips = (i < (TOTAL_HOSTS * 0.3)) ? 3000 : 2000; 
            
            List<Pe> peList = new ArrayList<Pe>();
            for (int p = 0; p < TOTAL_PES_PER_HOST; p++) {
                peList.add(new Pe(p, new PeProvisionerSimple(mips)));
            }
            hostList.add(new Host(
                i, new RamProvisionerSimple(HOST_RAM_MB), new BwProvisionerSimple(100000),
                1000000, peList, new VmSchedulerTimeShared(peList)
            ));
        }
        DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
                "x86", "Linux", "Xen", hostList, 10.0, 
                COST_PER_SEC, COST_PER_MEM, COST_PER_STORAGE, COST_PER_BW);
        try {
            return new Datacenter(name, characteristics, new VmAllocationPolicySimple(hostList), new LinkedList<Storage>(), 0);
        } catch (Exception e) { return null; }
    }

    private static DatacenterBroker createBroker() {
        try { return new DatacenterBroker("Broker"); } catch (Exception e) { return null; }
    }

    private static void printMetrics(List<Cloudlet> list) {
        double makespan = 0.0;
        double totalCost = 0.0;
        double totalCpuProcessingTime = 0.0;
        double totalMemoryUsedSeconds = 0.0; 
        int slaViolations = 0;

        for (Cloudlet c : list) {
            if (c.getFinishTime() > makespan) makespan = c.getFinishTime();
            totalCost += (c.getActualCPUTime() * COST_PER_SEC);
            
            totalCpuProcessingTime += c.getActualCPUTime();

            if (c instanceof DLRMTraceLoader.DLRMCloudlet) {
                DLRMTraceLoader.DLRMCloudlet dc = (DLRMTraceLoader.DLRMCloudlet) c;
                if (c.getFinishTime() > dc.getDeadline()) slaViolations++;
                
                totalMemoryUsedSeconds += (dc.getRam() * c.getActualCPUTime());
            }
        }

        // Capacity Calculations based on new HPC Infrastructure
        double totalCpuCapacity = (TOTAL_HOSTS * TOTAL_PES_PER_HOST) * makespan;
        double cpuUtilization = (totalCpuCapacity > 0) ? Math.min(1.0, totalCpuProcessingTime / totalCpuCapacity) : 0.0;

        double totalRamCapacity = ((long)TOTAL_HOSTS * HOST_RAM_MB) * makespan;
        double memUtilization = (totalRamCapacity > 0) ? Math.min(1.0, totalMemoryUsedSeconds / totalRamCapacity) : 0.0;

        double powerDelta = HOST_MAX_POWER_WATTS - HOST_IDLE_POWER_WATTS;
        double avgPower = HOST_IDLE_POWER_WATTS + (powerDelta * cpuUtilization);
        double energyKwh = (avgPower * TOTAL_HOSTS * makespan) / 3600000.0;

        System.out.println("\n===== FCFS RESULTS (120 Hosts - HPC Mode) =====");
        System.out.printf("Total Tasks      : %d%n", list.size());
        System.out.printf("Makespan         : %.2f sec%n", makespan);
        System.out.printf("Total Cost       : $%.2f%n", totalCost);
        System.out.printf("Energy           : %.2f kWh%n", energyKwh);
        System.out.printf("Avg CPU Util     : %.2f%%%n", cpuUtilization * 100);
        System.out.printf("Avg Memory Util  : %.2f%%%n", memUtilization * 100);
        System.out.printf("SLA Violation    : %.2f%%%n", ((double)slaViolations/list.size())*100);
        
        if (list.size() < 14000) {
            System.out.println("WARNING: Not all tasks executed. Check Cloudlet rejection logs.");
        }
        System.out.println("===============================================");
    }
}