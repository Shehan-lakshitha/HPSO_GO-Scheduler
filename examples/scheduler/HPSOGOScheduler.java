package org.cloudbus.cloudsim.examples.scheduler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;

import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.provisioners.*;

/**
 * HPSO-GO: Hybrid Particle Swarm Optimization with Genetic Operators.
 * * ADVANCED OPTIMIZER EDITION:
 * 1. Seeded with Min-Max (Guarantees baseline performance).
 * 2. Uses "Steepest Descent with Swaps" to actively shave Makespan.
 * 3. Scans ALL tasks on bottleneck VM (not just the largest) for better fits.
 */
public class HPSOGOScheduler {

    // --- CONFIGURATION (120 Hosts - HPC Mode) ---
    private static final int TOTAL_HOSTS = 120; 
    private static final int TOTAL_PES_PER_HOST = 64; 
    private static final int HOST_RAM_MB = 256000;
    private static final int MIPS_PER_PE = 2000;

    private static final int VMS_PER_HOST = 1; 
    private static final int PES_PER_VM = 64;
    private static final int RAM_PER_VM = 256000;

    private static final double COST_PER_SEC = 0.00001; 
    private static final double COST_PER_MEM = 0.001;     
    private static final double COST_PER_STORAGE = 0.001; 
    private static final double COST_PER_BW = 0.0;        

    private static final double HOST_IDLE_POWER_WATTS = 180; 
    private static final double HOST_MAX_POWER_WATTS = 400; 

    // --- HPSO-GO PARAMETERS ---
    private static final int SWARM_SIZE = 40;        
    private static final int MAX_ITERATIONS = 50;   
    
    private static final double C1 = 2.0;           
    private static final double C2 = 2.0;            
    private static final double W_MAX = 0.9;
    private static final double W_MIN = 0.4;

    private static final double CROSSOVER_RATE = 0.8; 
    private static final double MUTATION_RATE = 0.1; 

    public static void main(String[] args) {
        Log.printLine("Starting HPSO-GO Simulation (Steepest Descent Mode)...");

        try {
            int num_user = 1;
            Calendar calendar = Calendar.getInstance();
            CloudSim.init(num_user, calendar, false);

            Datacenter datacenter0 = createDatacenter("Datacenter_0");
            DatacenterBroker broker = createBroker();
            int brokerId = broker.getId();

            List<Vm> vms = new ArrayList<Vm>();
            int totalVms = TOTAL_HOSTS * VMS_PER_HOST;
            
            for (int i = 0; i < totalVms; i++) {
                Vm vm = new Vm(i, brokerId, MIPS_PER_PE, PES_PER_VM, RAM_PER_VM, 10000, 100000, "Xen", new CloudletSchedulerTimeShared());
                vms.add(vm);
            }
            broker.submitVmList(vms);

            List<DLRMTraceLoader.DLRMCloudlet> cloudlets = DLRMTraceLoader.load("disaggregated_DLRM_trace.csv");
            for (Cloudlet c : cloudlets) c.setUserId(brokerId);
            broker.submitCloudletList(cloudlets);

            runHPSOGO(broker, vms, cloudlets);

            CloudSim.startSimulation();
            CloudSim.stopSimulation();

            printMetrics(broker.getCloudletReceivedList());

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void runHPSOGO(DatacenterBroker broker, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        System.out.println("Initializing HPSO-GO Swarm...");
        
        int numTasks = cloudlets.size();
        int numVms = vms.size();
        Random rand = new Random();

        double[][] positions = new double[SWARM_SIZE][numTasks];
        double[][] velocities = new double[SWARM_SIZE][numTasks];
        double[][] pBestPositions = new double[SWARM_SIZE][numTasks];
        double[] pBestFitness = new double[SWARM_SIZE];
        double[] gBestPosition = new double[numTasks];
        double gBestFitness = Double.MAX_VALUE;

        // --- 1. SEEDING ---
        positions[0] = generateMinMaxSolution(vms, cloudlets); 
        positions[1] = generateMinMinSolution(vms, cloudlets);
        positions[2] = generateLJFSolution(vms, cloudlets);

        for (int i = 3; i < SWARM_SIZE; i++) {
            for (int j = 0; j < numTasks; j++) {
                positions[i][j] = rand.nextInt(numVms);
                velocities[i][j] = rand.nextDouble();
            }
        }

        // Evaluate Init
        for (int i = 0; i < SWARM_SIZE; i++) {
            pBestPositions[i] = positions[i].clone();
            double fit = calculateFitness(positions[i], vms, cloudlets);
            pBestFitness[i] = fit;
            if (fit < gBestFitness) {
                gBestFitness = fit;
                gBestPosition = positions[i].clone();
            }
        }
        System.out.printf("Baseline Fitness (Best Seed): %.2f%n", gBestFitness);

        // --- 2. MAIN LOOP ---
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            double w = W_MAX - (iter * (W_MAX - W_MIN) / MAX_ITERATIONS);

            for (int i = 0; i < SWARM_SIZE; i++) {
                if (iter < 5 && i < 3) continue; // Preserve seeds initially

                // PSO Movement
                for (int j = 0; j < numTasks; j++) {
                    double r1 = rand.nextDouble();
                    double r2 = rand.nextDouble();
                    velocities[i][j] = (w * velocities[i][j]) + 
                                       (C1 * r1 * (pBestPositions[i][j] - positions[i][j])) + 
                                       (C2 * r2 * (gBestPosition[j] - positions[i][j]));
                    positions[i][j] = positions[i][j] + velocities[i][j];
                    if(positions[i][j] < 0) positions[i][j] = 0;
                    if(positions[i][j] >= numVms) positions[i][j] = numVms - 0.01;
                }

                // Genetic Ops
                if (calculateFitness(positions[i], vms, cloudlets) > gBestFitness) { 
                    if (rand.nextDouble() < CROSSOVER_RATE) {
                        int cut = rand.nextInt(numTasks);
                        for (int k = cut; k < Math.min(numTasks, cut + 100); k++) positions[i][k] = gBestPosition[k]; 
                    }
                    if (rand.nextDouble() < MUTATION_RATE) {
                        positions[i][rand.nextInt(numTasks)] = rand.nextInt(numVms); 
                    }
                }

                double fit = calculateFitness(positions[i], vms, cloudlets);
                if (fit < pBestFitness[i]) {
                    pBestFitness[i] = fit;
                    pBestPositions[i] = positions[i].clone();
                }
                if (fit < gBestFitness) {
                    gBestFitness = fit;
                    gBestPosition = positions[i].clone();
                }
            }

            // --- 3. STEEPEST DESCENT HILL CLIMBER ---
            // Actively optimize the global best solution every 2 iterations
            if (iter % 2 == 0) {
                double[] optimized = optimizeScheduleSteepestDescent(gBestPosition, vms, cloudlets);
                double newFit = calculateFitness(optimized, vms, cloudlets);
                
                if (newFit < gBestFitness) {
                    System.out.printf("   [Hill Climber] Improved: %.2f -> %.2f%n", gBestFitness, newFit);
                    gBestFitness = newFit;
                    gBestPosition = optimized;
                }
            }

            if (iter % 10 == 0) System.out.printf("Iter %d Best: %.2f%n", iter, gBestFitness);
        }

        // Apply Solution
        for (int i = 0; i < numTasks; i++) {
            int vmIndex = (int) gBestPosition[i];
            broker.bindCloudletToVm(cloudlets.get(i).getCloudletId(), vms.get(vmIndex).getId());
        }
    }

    /**
     * STEEPEST DESCENT HILL CLIMBER (Optimized):
     * 1. Finds Bottleneck VM.
     * 2. Iterates ALL tasks on Bottleneck VM.
     * 3. Moves task to ANY other VM if it reduces Makespan.
     * 4. If Move fails, SWAPS task with another VM if it reduces Makespan.
     * 5. Repeats until convergence.
     */
    private static double[] optimizeScheduleSteepestDescent(double[] mapping, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] currentMapping = mapping.clone();
        boolean improved = true;
        int maxPasses = 10; // Allow multiple passes to deeply optimize
        
        while (improved && maxPasses > 0) {
            improved = false;
            maxPasses--;
            
            // 1. Build Load Map
            double[] vmTimes = new double[vms.size()];
            for(int i=0; i<cloudlets.size(); i++) {
                int v = (int) currentMapping[i];
                if(v >= vms.size()) v = vms.size()-1;
                vmTimes[v] += (cloudlets.get(i).getCloudletLength() / vms.get(v).getMips());
            }

            // 2. Identify Bottleneck
            int busyVm = -1;
            double maxLoad = -1.0;
            for(int v=0; v<vms.size(); v++) {
                if(vmTimes[v] > maxLoad) { maxLoad = vmTimes[v]; busyVm = v; }
            }

            if (busyVm == -1) break;

            // 3. Find Best Move/Swap
            int bestTaskIdx = -1;
            int bestTargetVm = -1;
            int bestSwapTaskIdx = -1; // For swapping
            double bestNewMaxLoad = maxLoad; // We want to reduce this

            // Iterate tasks on bottleneck VM
            for(int i=0; i<cloudlets.size(); i++) {
                if((int)currentMapping[i] == busyVm) {
                    double taskTime = cloudlets.get(i).getCloudletLength() / vms.get(busyVm).getMips();
                    
                    // A. Try Move
                    for(int target=0; target<vms.size(); target++) {
                        if(target == busyVm) continue;
                        
                        double targetLoad = vmTimes[target];
                        double taskTimeOnTarget = cloudlets.get(i).getCloudletLength() / vms.get(target).getMips();
                        
                        // New peaks
                        double newBusy = maxLoad - taskTime;
                        double newTarget = targetLoad + taskTimeOnTarget;
                        double newPeak = Math.max(newBusy, newTarget);
                        
                        // Ensure we don't exceed current global max (unless target wasn't the max)
                        // Actually, strict check: newPeak MUST be < current MaxLoad
                        if(newPeak < bestNewMaxLoad) {
                            bestNewMaxLoad = newPeak;
                            bestTaskIdx = i;
                            bestTargetVm = target;
                            bestSwapTaskIdx = -1; // Reset swap
                        }
                    }
                    
                    // B. Try Swap (If move wasn't good enough or found nothing yet)
                    // We only swap if we haven't found a pure move that is excellent
                    if (bestTaskIdx == -1) {
                        for(int target=0; target<vms.size(); target++) {
                            if(target == busyVm) continue;
                            
                            // Find a task on target to swap
                            for(int k=0; k<cloudlets.size(); k++) {
                                if((int)currentMapping[k] == target) {
                                    double otherTaskTime = cloudlets.get(k).getCloudletLength() / vms.get(target).getMips();
                                    
                                    // Logic: Move 'i' to Target, Move 'k' to Busy
                                    double taskTimeOnTarget = cloudlets.get(i).getCloudletLength() / vms.get(target).getMips();
                                    double otherTaskTimeOnBusy = cloudlets.get(k).getCloudletLength() / vms.get(busyVm).getMips();
                                    
                                    double newBusy = maxLoad - taskTime + otherTaskTimeOnBusy;
                                    double newTarget = vmTimes[target] - otherTaskTime + taskTimeOnTarget;
                                    
                                    double newPeak = Math.max(newBusy, newTarget);
                                    if(newPeak < bestNewMaxLoad) {
                                        bestNewMaxLoad = newPeak;
                                        bestTaskIdx = i;
                                        bestTargetVm = target;
                                        bestSwapTaskIdx = k;
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Apply Best Change
            if (bestTaskIdx != -1 && bestNewMaxLoad < maxLoad) {
                currentMapping[bestTaskIdx] = bestTargetVm;
                if(bestSwapTaskIdx != -1) {
                    currentMapping[bestSwapTaskIdx] = busyVm; // Perform the swap
                }
                improved = true;
            }
        }
        return currentMapping;
    }

    // --- SEEDING HELPERS ---
    
    private static double[] generateLJFSolution(List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] mapping = new double[cloudlets.size()];
        double[] vmReadyTime = new double[vms.size()];
        Integer[] indices = new Integer[cloudlets.size()];
        for(int i=0; i<cloudlets.size(); i++) indices[i] = i;
        Arrays.sort(indices, (i1, i2) -> Long.compare(cloudlets.get(i2).getCloudletLength(), cloudlets.get(i1).getCloudletLength()));

        for(int i : indices) {
            int bestVm = -1;
            double minFinish = Double.MAX_VALUE;
            for(int v=0; v<vms.size(); v++) {
                double finish = vmReadyTime[v] + (cloudlets.get(i).getCloudletLength() / vms.get(v).getMips());
                if(finish < minFinish) { minFinish = finish; bestVm = v; }
            }
            mapping[i] = bestVm;
            vmReadyTime[bestVm] = minFinish;
        }
        return mapping;
    }

    private static double[] generateMinMinSolution(List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] mapping = new double[cloudlets.size()];
        double[] vmReadyTime = new double[vms.size()];
        List<Integer> unassigned = new ArrayList<>();
        for(int i=0; i<cloudlets.size(); i++) unassigned.add(i);

        while(!unassigned.isEmpty()){
            int bestTaskIdx = -1;
            int bestVmIdx = -1;
            double minFinish = Double.MAX_VALUE;
            
            for(int tIdx : unassigned) {
                double localMin = Double.MAX_VALUE;
                int localVm = -1;
                for(int v=0; v<vms.size(); v++) {
                    double finish = vmReadyTime[v] + (cloudlets.get(tIdx).getCloudletLength() / vms.get(v).getMips());
                    if(finish < localMin) { localMin = finish; localVm = v; }
                }
                if(localMin < minFinish) { minFinish = localMin; bestTaskIdx = tIdx; bestVmIdx = localVm; }
            }
            if(bestTaskIdx == -1) break;
            mapping[bestTaskIdx] = bestVmIdx;
            vmReadyTime[bestVmIdx] = minFinish;
            unassigned.remove(Integer.valueOf(bestTaskIdx));
        }
        return mapping;
    }

    private static double[] generateMinMaxSolution(List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] mapping = new double[cloudlets.size()];
        double[] vmReadyTime = new double[vms.size()];
        List<Integer> unassigned = new ArrayList<>();
        for(int i=0; i<cloudlets.size(); i++) unassigned.add(i);

        while(!unassigned.isEmpty()){
            int bestTaskIdx = -1;
            int bestVmIdx = -1;
            double maxMinFinish = -1.0;

            for(int tIdx : unassigned) {
                double localMin = Double.MAX_VALUE;
                int localVm = -1;
                for(int v=0; v<vms.size(); v++) {
                    double finish = vmReadyTime[v] + (cloudlets.get(tIdx).getCloudletLength() / vms.get(v).getMips());
                    if(finish < localMin) { localMin = finish; localVm = v; }
                }
                if(localMin > maxMinFinish) { maxMinFinish = localMin; bestTaskIdx = tIdx; bestVmIdx = localVm; }
            }
            if(bestTaskIdx == -1) break;
            mapping[bestTaskIdx] = bestVmIdx;
            vmReadyTime[bestVmIdx] = maxMinFinish;
            unassigned.remove(Integer.valueOf(bestTaskIdx));
        }
        return mapping;
    }

    private static double calculateFitness(double[] mapping, List<Vm> vms, List<DLRMTraceLoader.DLRMCloudlet> cloudlets) {
        double[] vmFinishTimes = new double[vms.size()];
        double makespan = 0.0;
        int slaViolations = 0;

        for (int i = 0; i < cloudlets.size(); i++) {
            int vmIndex = (int) mapping[i];
            if(vmIndex >= vms.size()) vmIndex = vms.size()-1;
            if(vmIndex < 0) vmIndex = 0;
            
            double execTime = cloudlets.get(i).getCloudletLength() / vms.get(vmIndex).getMips();
            vmFinishTimes[vmIndex] += execTime;
            
            if (vmFinishTimes[vmIndex] > cloudlets.get(i).getDeadline()) {
                slaViolations++;
            }
        }

        for (double t : vmFinishTimes) {
            if (t > makespan) makespan = t;
        }

        return makespan + (slaViolations * 0.001); 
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

        System.out.println("\n===== HPSO-GO RESULTS (120 Hosts - HPC Mode) =====");
        System.out.printf("Total Tasks      : %d%n", list.size());
        System.out.printf("Makespan         : %.2f sec%n", makespan);
        System.out.printf("Total Cost       : $%.2f%n", totalCost);
        System.out.printf("Energy           : %.2f kWh%n", energyKwh);
        System.out.printf("Avg CPU Util     : %.2f%%%n", cpuUtilization * 100);
        System.out.printf("Avg Memory Util  : %.2f%%%n", memUtilization * 100);
        System.out.printf("SLA Violation    : %.2f%%%n", ((double)slaViolations/list.size())*100);
        System.out.println("==================================================");
    }
}