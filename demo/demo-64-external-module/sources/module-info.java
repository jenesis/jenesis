/**
 * @jenesis.release 25
 * @jenesis.main sample.Sample
 * @jenesis.pin plugin.greeting/maven/build.jenesis/build.jenesis 0.19.0 SHA-256/cf72edace00bebd2115f811c9d9ed6136025661124858d919ed5ac091733eaa6
 * @jenesis.pin plugin.greeting/maven/build.jenesis/build.jenesis/pom 0.19.0 SHA-256/9804588d68417ec0f0f2a16b6adc580a05e3764c5413a874f043bb0dbf75509e
 * @jenesis.pin plugin.greeting/maven/demo.plugin/demo.plugin 1.0.0 SHA-256/51d91737cbf73b1420a8ffb3406942693500c0acb8173ee4dfa0feb7a566017f
 * @jenesis.pin plugin.greeting/maven/demo.plugin/demo.plugin/pom 1.0.0 SHA-256/7b1256db2fbec496d305baf707881f58550ef39c9a14743c99057a656001fa85
 * @jenesis.pin plugin.greeting/maven/org.json/json 20260719 SHA-256/c243f45f9590c12694a4142ed3f07fc70dfb71e4daebd05ae234bf92a2da92a6
 * @jenesis.pin plugin.greeting/maven/org.json/json/pom 20260719 SHA-256/f1505d95d0416e2b2e239d19c278425f6cf8533e89958e8e0b4bcd7c79689771
 * @jenesis.pin plugin.greeting/module/build.jenesis 0.19.0 SHA-256/cf72edace00bebd2115f811c9d9ed6136025661124858d919ed5ac091733eaa6
 * @jenesis.pin plugin.greeting/module/demo.plugin 1.0.0 SHA-256/51d91737cbf73b1420a8ffb3406942693500c0acb8173ee4dfa0feb7a566017f
 * @jenesis.pin plugin.greeting/module/org.json 20260522 SHA-256/d671b45e5954211f3566722aa614fbd3b5d46e95f4f9da4dc58c173280bb1799
 */
module demo.internal {
    exports sample;
}
