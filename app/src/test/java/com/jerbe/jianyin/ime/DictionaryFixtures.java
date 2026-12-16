package com.jerbe.jianyin.ime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class DictionaryFixtures {
    static BaseDictionary load() throws IOException {
        return BaseDictionary.read(file -> Files.newInputStream(Path.of("app/src/main/assets", file)));
    }
}
