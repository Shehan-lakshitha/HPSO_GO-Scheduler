package org.cloudbus.cloudsim.examples.scheduler;

import java.util.*;
import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.provisioners.*;

public class ACOScheduler {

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

    // ACO Params
    private static final int ACO_ANTS = 15;
    private static final int ACO_ITERATIONS = 30;
    private static final double ACO_ALPHA = 1.0;
    private static final double ACO_BETA = 2.0;
    private static final double ACO_EVAPORATION = 0.1;
    private static final double ACO_Q = 100.0;

    public static void main(String[] args) {
        Log.printLine("Starting ACO Simulation (Standardized - HPC Mode)...");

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

            runACO(broker, vms, cloudlets);

            CloudSim.startSimulation();
            CloudSim.stopSimulation();

            printMetrics(broker.getCloudletReceivedList());

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void runACO(DatacenterBroker broker, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        System.out.println("Running ACO Logic...");
        int nC = cloudlets.size();
        int nV = vms.size();
        
        double[][] pheromones = new double[nC][nV];
        for(int i=0; i<nC; i++) Arrays.fill(pheromones[i], 0.1);

        int[] globalBestMap = new int[nC];
        double globalBestMakespan = Double.MAX_VALUE;

        for (int iter = 0; iter < ACO_ITERATIONS; iter++) {
            int[] iterBestMap = null;
            double iterBestMakespan = Double.MAX_VALUE;

            for (int k = 0; k < ACO_ANTS; k++) {
                int[] antMap = new int[nC];
                double[] vmFinish = new double[nV];

                for (int cIdx = 0; cIdx < nC; cIdx++) {
                    DLRMTraceLoader.DLRMCloudlet cl = cloudlets.get(cIdx);
                    double[] probs = new double[nV];
                    double sum = 0.0;

                    for (int vIdx = 0; vIdx < nV; vIdx++) {
                        Vm vm = vms.get(vIdx);
                        double exec = cl.getCloudletLength() / vm.getMips();
                        double finish = vmFinish[vIdx] + exec;
                        double deadlineBonus = (finish < cl.getDeadline()) ? 5.0 : 1.0;
                        double eta = (1.0 / finish) * deadlineBonus;
                        double tau = pheromones[cIdx][vIdx];
                        probs[vIdx] = Math.pow(tau, ACO_ALPHA) * Math.pow(eta, ACO_BETA);
                        sum += probs[vIdx];
                    }

                    double r = new Random().nextDouble() * sum;
                    int sel = -1;
                    double partial = 0.0;
                    for (int vIdx = 0; vIdx < nV; vIdx++) {
                        partial += probs[vIdx];
                        if (partial >= r) { sel = vIdx; break; }
                    }
                    if (sel == -1) sel = nV - 1;

                    antMap[cIdx] = sel;
                    vmFinish[sel] += (cl.getCloudletLength() / vms.get(sel).getMips());
                }

                double antMs = 0.0;
                for(double t : vmFinish) if(t > antMs) antMs = t;

                if(antMs < iterBestMakespan){
                    iterBestMakespan = antMs;
                    iterBestMap = antMap;
                }
            }

            if(iterBestMakespan < globalBestMakespan){
                globalBestMakespan = iterBestMakespan;
                globalBestMap = iterBestMap.clone();
            }

            for(int i=0; i<nC; i++)
                for(int j=0; j<nV; j++)
                    pheromones[i][j] *= (1.0 - ACO_EVAPORATION);

            if(iterBestMap != null){
                double deposit = ACO_Q / iterBestMakespan;
                for(int i=0; i<nC; i++){
                    pheromones[i][iterBestMap[i]] += deposit;
                }
            }
            if(iter % 5 == 0) System.out.printf("Iter %d Best: %.2f%n", iter, iterBestMakespan);
        }

        for(int i=0; i<nC; i++){
            broker.bindCloudletToVm(cloudlets.get(i).getCloudletId(), vms.get(globalBestMap[i]).getId());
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

        System.out.println("\n===== ACO RESULTS (120 Hosts - HPC Mode) =====");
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
        System.out.println("==============================================");
    }
}