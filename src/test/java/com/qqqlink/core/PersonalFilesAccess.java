package com.qqqlink.core;

/** Test access to the built-in personal file patterns. */
public final class PersonalFilesAccess {
    private PersonalFilesAccess() {}

    public static PersonalFiles builtIn() { return new PersonalFiles(PersonalFiles.BUILT_IN); }
}
