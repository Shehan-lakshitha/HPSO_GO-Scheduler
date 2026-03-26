package org.cloudbus.cloudsim.examples.scheduler;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.Arrays;
import java.util.Collections; // Added for Max-Min sorting

import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.provisioners.*;

/**
 * Particle Swarm Optimization (PSO) Scheduler Example.
 * OPTIMIZED HPC VERSION - REV 2:
 * - Uses MAX-MIN Seeding (better for Makespan than Min-Min).
 * - Multi-heuristic initialization (Max-Min, Min-Min, RR).
 * - Corrected PE-aware fitness function.
 */
public class PSOScheduler {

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

    // --- PSO SPECIFIC PARAMETERS ---
    private static final int PSO_PARTICLES = 30;     
    private static final int PSO_ITERATIONS = 60;    // Increased slightly
    private static final double C1 = 2.0;            
    private static final double C2 = 2.0;            
    private static final double W_UPPER = 0.9;       
    private static final double W_LOWER = 0.4;       

    public static void main(String[] args) {
        Log.printLine("Starting PSO Simulation (Max-Min Seeding)...");

        try {
            int num_user = 1;
            Calendar calendar = Calendar.getInstance();
            CloudSim.init(num_user, calendar, false);

            Datacenter datacenter0 = createDatacenter("Datacenter_0");
            DatacenterBroker broker = createBroker();
            int brokerId = broker.getId();

            // Create VMs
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

            // --- RUN PSO ALGORITHM ---
            runPSO(broker, vms, cloudlets);

            CloudSim.startSimulation();
            CloudSim.stopSimulation();

            printMetrics(broker.getCloudletReceivedList());

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void runPSO(DatacenterBroker broker, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        System.out.println("Running PSO with Multi-Heuristic Seeding...");
        
        int numTasks = cloudlets.size();
        int numVms = vms.size();
        
        double[][] positions = new double[PSO_PARTICLES][numTasks];
        double[][] velocities = new double[PSO_PARTICLES][numTasks];
        
        double[][] pBestPositions = new double[PSO_PARTICLES][numTasks];
        double[] pBestFitness = new double[PSO_PARTICLES];
        
        double[] gBestPosition = new double[numTasks];
        double gBestFitness = Double.MAX_VALUE;

        Random rand = new Random();

        // 1. Generate Heuristic Seeds
        double[] maxMinSeed = getHeuristicMapping(vms, cloudlets, true);  // Max-Min (Particle 0)
        double[] minMinSeed = getHeuristicMapping(vms, cloudlets, false); // Min-Min (Particle 1)
        double[] rrSeed = getRoundRobinMapping(vms, cloudlets);           // Round Robin (Particle 2)

        // 2. Initialization Step
        for (int i = 0; i < PSO_PARTICLES; i++) {
            for (int j = 0; j < numTasks; j++) {
                if (i == 0) {
                    positions[i][j] = maxMinSeed[j]; // Seed 1: Max-Min (Usually best for Makespan)
                    velocities[i][j] = 0.0;          // Start stationary to evaluate seed purely
                } else if (i == 1) {
                    positions[i][j] = minMinSeed[j]; // Seed 2: Min-Min
                    velocities[i][j] = 0.0;
                } else if (i == 2) {
                    positions[i][j] = rrSeed[j];     // Seed 3: Round Robin
                    velocities[i][j] = 0.0;
                } else {
                    // Random Initialization for the rest
                    positions[i][j] = rand.nextInt(numVms); 
                    velocities[i][j] = rand.nextDouble() * numVms - (numVms / 2.0); 
                }
                pBestPositions[i][j] = positions[i][j];
            }
            
            double fitness = evaluateFitness(positions[i], vms, cloudlets);
            pBestFitness[i] = fitness;
            
            if (fitness < gBestFitness) {
                gBestFitness = fitness;
                System.arraycopy(positions[i], 0, gBestPosition, 0, numTasks);
            }
        }
        
        System.out.printf("Initial Best Fitness (Pre-Optimization): %.2f%n", gBestFitness);

        // 3. Main PSO Loop
        for (int iter = 0; iter < PSO_ITERATIONS; iter++) {
            double w = W_UPPER - (iter * (W_UPPER - W_LOWER) / PSO_ITERATIONS);

            for (int i = 0; i < PSO_PARTICLES; i++) {
                for (int j = 0; j < numTasks; j++) {
                    double r1 = rand.nextDouble();
                    double r2 = rand.nextDouble();

                    velocities[i][j] = (w * velocities[i][j]) + 
                                       (C1 * r1 * (pBestPositions[i][j] - positions[i][j])) + 
                                       (C2 * r2 * (gBestPosition[j] - positions[i][j]));

                    positions[i][j] = positions[i][j] + velocities[i][j];

                    // Boundary Handling
                    if (positions[i][j] < 0) {
                        positions[i][j] = 0;
                        velocities[i][j] = 0; 
                    } else if (positions[i][j] >= numVms) {
                        positions[i][j] = numVms - 0.01;
                        velocities[i][j] = 0;
                    }
                }

                double currentFitness = evaluateFitness(positions[i], vms, cloudlets);

                if (currentFitness < pBestFitness[i]) {
                    pBestFitness[i] = currentFitness;
                    System.arraycopy(positions[i], 0, pBestPositions[i], 0, numTasks);
                }

                if (currentFitness < gBestFitness) {
                    gBestFitness = currentFitness;
                    System.arraycopy(positions[i], 0, gBestPosition, 0, numTasks);
                }
            }
        }

        System.out.println("Applying Global Best PSO Mapping...");
        for (int i = 0; i < numTasks; i++) {
            int vmIndex = (int) gBestPosition[i];
            if (vmIndex >= numVms) vmIndex = numVms - 1;
            if (vmIndex < 0) vmIndex = 0;
            broker.bindCloudletToVm(cloudlets.get(i).getCloudletId(), vms.get(vmIndex).getId());
        }
    }

    /**
     * Generates seeds for Min-Min (isMax=false) or Max-Min (isMax=true).
     * Max-Min usually provides better Makespan by scheduling large tasks first.
     */
    private static double[] getHeuristicMapping(List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets, boolean isMaxMin) {
        int numTasks = cloudlets.size();
        int numVms = vms.size();
        double[] mapping = new double[numTasks];
        double[] vmLoadTime = new double[numVms]; // Track current load on VM

        Integer[] sortedIndices = new Integer[numTasks];
        for (int i = 0; i < numTasks; i++) sortedIndices[i] = i;
        
        // Sorting: Max-Min (Desc) or Min-Min (Asc)
        Arrays.sort(sortedIndices, (a, b) -> {
            long lenA = cloudlets.get(a).getCloudletLength();
            long lenB = cloudlets.get(b).getCloudletLength();
            return isMaxMin ? Long.compare(lenB, lenA) : Long.compare(lenA, lenB);
        });

        for (int idx : sortedIndices) {
            DLRMTraceLoader.DLRMCloudlet cl = cloudlets.get(idx);
            int bestVm = 0;
            double minFinishTime = Double.MAX_VALUE;

            for (int v = 0; v < numVms; v++) {
                // IMPORTANT: Load must consider Number of PEs for realistic estimation
                double capacity = vms.get(v).getMips() * vms.get(v).getNumberOfPes();
                double execTime = cl.getCloudletLength() / capacity; 
                double finishTime = vmLoadTime[v] + execTime;
                
                if (finishTime < minFinishTime) {
                    minFinishTime = finishTime;
                    bestVm = v;
                }
            }
            mapping[idx] = bestVm; 
            vmLoadTime[bestVm] = minFinishTime; 
        }
        return mapping;
    }

    private static double[] getRoundRobinMapping(List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] mapping = new double[cloudlets.size()];
        for(int i=0; i<cloudlets.size(); i++) {
            mapping[i] = i % vms.size();
        }
        return mapping;
    }

    /**
     * Fitness Evaluation: Optimized to consider multi-core parallel processing.
     */
    private static double evaluateFitness(double[] mapping, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] vmFinishTimes = new double[vms.size()];
        double makespan = 0.0;
        int slaViolations = 0;
        
        for (int i = 0; i < cloudlets.size(); i++) {
            int vmIndex = (int) mapping[i];
            if (vmIndex >= vms.size()) vmIndex = vms.size() - 1;
            
            Vm vm = vms.get(vmIndex);
            DLRMTraceLoader.DLRMCloudlet cl = cloudlets.get(i);
            
            // CORRECTED: Divide by Number of PEs to reflect TimeShared parallel throughput
            double totalMips = vm.getMips() * vm.getNumberOfPes();
            double execTime = cl.getCloudletLength() / totalMips; 
            
            vmFinishTimes[vmIndex] += execTime;

            // Simple deadline check based on estimated finish
            if (vmFinishTimes[vmIndex] > cl.getDeadline()) {
                slaViolations++;
            }
        }

        for (double t : vmFinishTimes) {
            if (t > makespan) makespan = t;
        }
        
        // Slightly reduced penalty weight to prioritize Makespan optimization
        return makespan + (slaViolations * 1000.0);
    }

    private static Datacenter createDatacenter(String name) {
        List<Host> hostList = new ArrayList<Host>();
        for (int i = 0; i < TOTAL_HOSTS; i++) {
            int mips = (i < (TOTAL_HOSTS * 0.3)) ? 3000 : 2000; 
            List<Pe> peList = new ArrayList<Pe>();
            for (int p = 0; p < TOTAL_PES_PER_HOST; p++) {
                peList.add(new Pe(p, new PeProvisionerSimple(mips)));
            }
            hostList.add(new Host(i, new RamProvisionerSimple(HOST_RAM_MB), new BwProvisionerSimple(100000), 1000000, peList, new VmSchedulerTimeShared(peList)));
        }
        DatacenterCharacteristics characteristics = new DatacenterCharacteristics("x86", "Linux", "Xen", hostList, 10.0, COST_PER_SEC, COST_PER_MEM, COST_PER_STORAGE, COST_PER_BW);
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

        System.out.println("\n===== PSO RESULTS (120 Hosts - HPC Mode) =====");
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