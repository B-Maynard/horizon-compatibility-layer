package horizon.compat;

/** Last vanilla setFeatureSeed arguments. Reading them does not advance the RNG. */
public interface FeatureSeed {
    String hc$seedInputs();
}
