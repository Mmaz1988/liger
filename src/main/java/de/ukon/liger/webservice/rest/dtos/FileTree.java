package de.ukon.liger.webservice.rest.dtos;


import java.io.File;
import java.util.ArrayList;
import java.util.List;

// File tree class to hold metadata
public class FileTree {
    private String name;
    private String path;
    private boolean isDirectory;
    private List<FileTree> children;  // Only for directories

    // Constructor
    public FileTree(String name, String path, boolean isDirectory) {
        this.name = name;
        this.path = path;
        this.isDirectory = isDirectory;
        this.children = new ArrayList<>();
    }

    // Getters and setters (omitted for brevity)

    // Recursive method to build the tree
    public static FileTree buildFileTree(File file) {
        FileTree node = new FileTree(file.getName(), file.getPath(), file.isDirectory());

        if (file.isDirectory()) {
            File[] subFiles = file.listFiles();
            if (subFiles != null) {
                for (File subFile : subFiles) {
                    node.getChildren().add(buildFileTree(subFile));  // Recursive call
                }
            }
        }

        return node;
    }

    // Usage example
    public FileTree getFileTree(String rootDirPath) {
        File rootDir = new File(rootDirPath);
        return buildFileTree(rootDir);
    }



    // Getters
    public String getName() {
        return name;
    }

    public String getPath() {
        return path;
    }

    public boolean isDirectory() {
        return isDirectory;
    }

    // Getter for children
    public List<FileTree> getChildren() {
        return children;
    }

}