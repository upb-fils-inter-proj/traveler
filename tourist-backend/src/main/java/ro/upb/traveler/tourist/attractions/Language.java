package ro.upb.traveler.tourist.attractions;

/** The languages of the app. */
enum Language {
  RO("ro"),
  EN("en");

  private final String code;

  Language(String code) {
    this.code = code;
  }

  String code() {
    return code;
  }

  /** The language of a {@code lang} parameter; anything but ro or en is a 400. */
  static Language parse(String value) {
    for (Language language : values()) {
      if (language.code.equals(value)) {
        return language;
      }
    }
    throw new InvalidRequestException("lang must be ro or en");
  }
}
