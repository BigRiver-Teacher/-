package com.example.elderly.service.reports;

import java.io.*;
import java.nio.file.Path;

interface ReportWriter extends Closeable {
    default void line(String text) throws IOException {}
    void row(String[] labels,Object[] values) throws IOException;
    void finish(Path target) throws IOException;
}
