import module tools.jackson.databind;

record Student(String name, int grade) {
}

/**
 * Prints each named student as JSON.
 *
 * @jenesis.pin tools.jackson.databind 3.1.2
 * @jenesis.pin org.apache.commons.lang3 3.20.0
 */
void main(String... names) {
    ObjectMapper mapper = new ObjectMapper();
    for (String name : names) {
        IO.println(mapper.writeValueAsString(new Student(Names.display(name), 1)));
    }
}
