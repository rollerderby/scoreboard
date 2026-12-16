package com.carolinarollergirls.scoreboard.utils;

import static org.junit.Assert.fail;

import java.io.File;

/** WFTDA's blank statsbooks for the tests. They may not be distributed, so they aren't in the repository. */
public class BlankStatsbooks {
    /** Fails the test with a hint where to get the blank if it's missing. */
    public static File get(String name) {
        File f = new File("tests/statsbooks/" + name);
        if (!f.isFile()) {
            fail(f.getPath() + " is missing: download https://static.wftda.com/stats/" + name +
                 " into tests/statsbooks/ (see tests/statsbooks/README.md)");
        }
        return f;
    }
}
