/**
 * Prints each named student as JSON.
 *
 * @jenesis.pin tools.jackson.databind 3.1.2
 */
import module tools.jackson.databind;

record Student(String name, int grade) {
}

void main(String... names) {
    ObjectMapper mapper = new ObjectMapper();
    for (String name : names) {
        IO.println(mapper.writeValueAsString(new Student(name, 1)));
    }
}
