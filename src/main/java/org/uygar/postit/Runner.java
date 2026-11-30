package org.uygar.postit;

public class Runner {

    public static void main(String[] args) {
        // JavaFX refuses many working graphics cards (e.g. Intel Iris Xe with Mesa) and then draws
        // everything with the CPU, which makes scrolling PDFs and boards lag: use the GPU anyway.
        // POST_MANAGER_SOFTWARE_RENDERING=1 goes back to drawing with the CPU if the GPU misbehaves.
        if (System.getenv("POST_MANAGER_SOFTWARE_RENDERING") == null && System.getProperty("prism.forceGPU") == null)
            System.setProperty("prism.forceGPU", "true");
        Main.main(args);
    }

}