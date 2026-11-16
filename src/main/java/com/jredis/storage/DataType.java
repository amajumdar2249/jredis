package com.jredis.storage;

/**
 * Supported Redis data types in jredis.
 */
public enum DataType {
    STRING("string"),
    LIST("list"),
    HASH("hash"),
    SET("set");

    private final String typeName;

    DataType(String typeName) {
        this.typeName = typeName;
    }

    public String getTypeName() {
        return typeName;
    }
}
