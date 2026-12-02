package ro.upb.traveler.tourist.account;

import java.util.ArrayList;
import java.util.List;

/** The admin backend in memory: records the subjects it was asked to delete, or fails. */
class RecordingIdentityEraser implements IdentityEraser {

  final List<String> deleted = new ArrayList<>();
  private boolean down;

  void setDown(boolean down) {
    this.down = down;
  }

  void reset() {
    deleted.clear();
    down = false;
  }

  @Override
  public Result delete(String subject) {
    if (down) {
      throw new IllegalStateException("admin backend is down");
    }
    deleted.add(subject);
    return Result.DELETED;
  }
}
