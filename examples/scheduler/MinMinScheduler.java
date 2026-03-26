package org.cloudbus.cloudsim.examples.scheduler;

import java.util.*;
import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.provisioners.*;

public class MinMinScheduler {

    // --- STANDARD CONFIGURATION (HPC MODE) ---
    private static final int TOTAL_HOSTS = 120; 
    private static final int TOTAL_PES_PER_HOST = 64; 
    private static final int HOST_RAM_MB = 256000;
    private static final int MIPS_PER_PE = 2000;

    private static final int VMS_PER_HOST = 1; 
    private static final int PES_PER_VM = 64;   
    private static final int RAM_PER_VM = 256000;
    
    // Pricing
    private static final double COST_PER_SEC = 0.00001; 
    private static final double COST_PER_MEM = 0.001;     
    private static final double COST_PER_STORAGE = 0.001; 
    private static final double COST_PER_BW = 0.0;        

    // Power
    private static final double HOST_IDLE_POWER_WATTS = 180; 
    private static final double HOST_MAX_POWER_WATTS = 400; 

    public static void main(String[] args) {
        Log.printLine("Starting Min-Min Simulation (Standardized - HPC Mode)...");

        try {
            int num_user = 1;
            Calendar calendar = Calendar.getInstance();
            CloudSim.init(num_user, calendar, false);

            Datacenter datacenter0 = createDatacenter("Datacenter_0");
            DatacenterBroker broker = createBroker();
            int brokerId = broker.getId();

            List<Vm> vms = new ArrayList<Vm>();
            int vmCount = TOTAL_HOSTS * VMS_PER_HOST;
            
            for (int i = 0; i < vmCount; i++) {
                Vm vm = new Vm(i, brokerId, MIPS_PER_PE, PES_PER_VM, RAM_PER_VM, 10000, 100000, "Xen", new CloudletSchedulerTimeShared());
                vms.add(vm);
            }
            broker.submitVmList(vms);

            List<DLRMTraceLoader.DLRMCloudlet> cloudlets = DLRMTraceLoader.load("disaggregated_DLRM_trace.csv");
            for (Cloudlet c : cloudlets) c.setUserId(brokerId);
            broker.submitCloudletList(cloudlets);

            // Execution
            runMinMin(broker, vms, cloudlets);

            CloudSim.startSimulation();
            CloudSim.stopSimulation();

            printMetrics(broker.getCloudletReceivedList());

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void runMinMin(DatacenterBroker broker, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        System.out.println("Running Min-Min Logic...");
        List<Cloudlet> unassigned = new ArrayList<Cloudlet>(cloudlets);
        Map<Integer, Double> vmReadyTime = new HashMap<Integer, Double>();
        for(Vm v : vms) vmReadyTime.put(v.getId(), 0.0);

        while(!unassigned.isEmpty()){
            Cloudlet bestCloudlet = null;
            Vm bestVm = null;
            double minMinTime = Double.MAX_VALUE;

            // Simple iteration to find best assignment
            for(Cloudlet cl : unassigned){
                double localMin = Double.MAX_VALUE;
                Vm localVm = null;
                for(Vm vm : vms){
                    double ready = vmReadyTime.get(vm.getId());
                    double exec = cl.getCloudletLength() / vm.getMips();
                    double finish = ready + exec;
                    if(finish < localMin){
                        localMin = finish;
                        localVm = vm;
                    }
                }
                if(localMin < minMinTime){
                    minMinTime = localMin;
                    bestCloudlet = cl;
                    bestVm = localVm;
                }
            }
            
            if(bestCloudlet != null){
                broker.bindCloudletToVm(bestCloudlet.getCloudletId(), bestVm.getId());
                vmReadyTime.put(bestVm.getId(), minMinTime);
                unassigned.remove(bestCloudlet);
            } else { break; }
        }
    }

    private static Datacenter createDatacenter(String name) {
        List<Host> hostList = new ArrayList<Host>();
        for (int i = 0; i < TOTAL_HOSTS; i++) {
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

        double totalCpuCapacity = (TOTAL_HOSTS * TOTAL_PES_PER_HOST) * makespan;
        double cpuUtilization = (totalCpuCapacity > 0) ? Math.min(1.0, totalCpuProcessingTime / totalCpuCapacity) : 0.0;

        double totalRamCapacity = ((long)TOTAL_HOSTS * HOST_RAM_MB) * makespan;
        double memUtilization = (totalRamCapacity > 0) ? Math.min(1.0, totalMemoryUsedSeconds / totalRamCapacity) : 0.0;

        double powerDelta = HOST_MAX_POWER_WATTS - HOST_IDLE_POWER_WATTS;
        double avgPower = HOST_IDLE_POWER_WATTS + (powerDelta * cpuUtilization);
        double energyKwh = (avgPower * TOTAL_HOSTS * makespan) / 3600000.0;

        System.out.println("\n===== MIN-MIN RESULTS (120 Hosts - HPC Mode) =====");
        System.out.printf("Total Tasks      : %d%n", list.size());
        System.out.printf("Makespan         : %.2f sec%n", makespan);
        System.out.printf("Total Cost       : $%.2f%n", totalCost);
        System.out.printf("Energy           : %.2f kWh%n", energyKwh);
        System.out.printf("Avg CPU Util     : %.2f%%%n", cpuUtilization * 100);
        System.out.printf("Avg Memory Util  : %.2f%%%n", memUtilization * 100);
        System.out.printf("SLA Violation    : %.2f%%%n", ((double)slaViolations/list.size())*100);
        
        if (list.size() < 14000) {
            System.out.println("WARNING: Not all tasks executed. Tasks may still exceed VM size.");
        }
        System.out.println("==================================================");
    }
}