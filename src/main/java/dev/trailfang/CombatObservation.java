package dev.trailfang;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;

/** Write-only for AI. No retained entities or position history. Build a snapshot only on request. */
final class CombatObservation {
    enum Move {
        START("첫걸음"), PENDING("경로 대기 중 접근"), WALK("걸어서 접근"), BRAKE("관성으로 접근"), SPACE("간격 유지"),
        ANGLE("옆으로 접근"), EVADE("비켜서기"), LEAP("도약"), CONTACT("접촉");
        final String ko;
        Move(String ko) { this.ko = ko; }
    }

    enum Bite {
        ATTEMPT("물기 시도"), PASS("공격권 양보"), TAKE("공격권 인수"), WAIT("물기 대기"), IMMUNE("피격 보호 대기");
        final String ko;
        Bite(String ko) { this.ko = ko; }
    }

    enum Defense {
        SIDE("옆으로 피하기"), PASS_OWNER("주인 곁으로 빠져나가기"), AXIS("공격 범위 벗어나기"),
        RESTART("재접근 경계"), RETURNING("이전 상대 경계"), HOLD("추격자 거리 유지"),
        EXIT("막다른 길에서 탈출"), STAND("구석에서 맞서기"), RESCUE("추격 중 긴급 구조"),
        SPEAR("창날 옆으로 피하기"), INSIDE("창끝 안쪽 유지"), PULL("창 돌진 유도"),
        FLANK("창 옆으로 접근"), PRESS("물러나는 피글린에 붙기"), RUN_WITH("창과 나란히 달리기"),
        DROP("낙하하는 창 피하기"), OPENING("창을 내린 틈에 옆으로 붙기");
        final String ko;
        Defense(String ko) { this.ko = ko; }
    }

    private long spearAt = -100;
    private String chargeAim, chargeFocus, chargeType;
    private double chargeAlignment;
    private int spearTarget;
    private double speed, bonus, room;
    private Defense defense;
    private long defenseAt = -100;
    private Move move;
    private Bite bite;
    private int movingTo, biting;
    private long moveAt = -100, biteAt = -100;

    void spear(Mob target, long now, SpearSpace.Window estimate) {
        spearTarget = target.getEntityId();
        spearAt = now;
        speed = estimate.speed();
        bonus = estimate.bonus();
        room = estimate.room();
    }

    void defense(Defense next, long now) {
        defense = next;
        defenseAt = now;
    }

    // A wolf can be in a charge aimed at someone else. Capture both targets
    // at the decision, before pack orders or a bite can change either one.
    void running(Companion c, Mob source, double x, double z) {
        chargeAim = aim(c, source);
        var focus = c.wolf.getTarget();
        chargeFocus = focus == source ? "SOURCE" : focus == null ? "NONE" : "OTHER";
        var mount = source.getVehicle();
        chargeType = mount == null ? "FOOT" : "MOUNT";
        var v = (mount == null ? source : mount).getVelocity();
        double speed = Math.hypot(v.getX(), v.getZ());
        chargeAlignment = speed < .001 ? 0 : (v.getX()*x + v.getZ()*z) / speed;
    }

    void move(Move next, LivingEntity target, long now) {
        move = next;
        moveAt = now;
        movingTo = target.getEntityId();
    }

    void bite(Bite next, LivingEntity target, long now) {
        // A later goal can see the cooldown started by this very turn.
        if (now == biteAt && (next == Bite.WAIT || next == Bite.IMMUNE)) return;
        bite = next;
        biteAt = now;
        biting = target.getEntityId();
    }

    private static String state(Companion c, long now) {
        if (c.paused) return "PAUSED";
        if (c.transferring) return "TRANSFER";
        if (c.wolf.isSitting()) return "SITTING";
        if (c.wolf.isInsideVehicle() || c.wolf.isLeashed() || !c.wolf.isAware() || !c.wolf.hasAI()) return "HELD";
        if (c.escape != null) return "ESCAPE";
        if (c.retreating || now < c.runUntil || c.pressure.fleeing(now)) return "RETREAT";
        if (c.intercept != null) return "INTERCEPT";
        if (c.sidestep.leads(now)) return "DODGE";
        if (c.reflex.leads(now)) return "REFLEX";
        if (c.diving.active) return "DIVE";
        if (c.returningToOwner || c.returningHome || now < c.recallUntil) return "RETURN";
        if (c.kite != null) return "KITE";
        if (c.assisting != null) return "ASSIST";
        if (c.restricted) return "RESTRICTED";
        if (c.sitHome != null) return "POST";
        if (c.wolf.getTarget() != null) return c.counter ? "COUNTER" : c.urgent ? "URGENT" : "ENGAGE";
        if (c.guardDuty) return "GUARD";
        return c.goal.followingOwner() ? "FOLLOW" : "IDLE";
    }

    private static String number(double value) {
        return Double.toString(Math.round(value * 1000) / 1000.0);
    }

    private static String aim(Companion c, Mob mob) {
        LivingEntity t = mob.getTarget();
        if (t == null) return "NONE";
        if (t == c.wolf) return "SELF";
        if (c.ownerId.equals(t.getUniqueId())) return "OWNER";
        if (t instanceof Wolf w && c.ownerId.equals(w.getOwnerUniqueId())) return "PACK";
        return "OTHER";
    }

    /** GuardLab reads this optional, version-independent set of named values. No UUIDs or names. */
    Map<String, String> sample(Companion c) {
        long now = c.app.time;
        Wolf w = c.wolf;
        var result = new LinkedHashMap<String, String>();
        result.put("combatState", state(c, now));
        if (defense != null && now - defenseAt <= 4) {
            result.put("defenseMove", defense.name());
            result.put("defenseAge", Long.toString(now - defenseAt));
            if (defense == Defense.RUN_WITH && chargeAim != null) {
                result.put("chargeAim", chargeAim);
                result.put("chargeFocus", chargeFocus);
                result.put("chargeType", chargeType);
                result.put("chargeAlignment", number(chargeAlignment));
            }
        }
        result.put("routeState", c.motion.airborne() ? "AIR" : c.goal.route.active() ? c.goal.route.status()
            : w.getPathfinder().hasPath() ? "PATH" : "NONE");
        var owner = c.owner();
        if (owner != null && owner.getWorld() == w.getWorld()) {
            result.put("ownerGap", number(w.getLocation().distance(owner.getLocation())));
        }
        LivingEntity target = w.getTarget();
        if (target == null || !target.isValid() || w.getWorld() != target.getWorld()) return result;
        int id = target.getEntityId();
        if (move != null && movingTo == id && now - moveAt <= 2) {
            result.put("entryMove", move.name());
            result.put("entryAge", Long.toString(now - moveAt));
        }
        if (bite != null && biting == id && now - biteAt <= 2) {
            result.put("biteAction", bite.name());
            result.put("biteAge", Long.toString(now - biteAt));
        }
        var delta = target.getLocation().clone().subtract(w.getLocation()).toVector();
        result.put("targetGap", number(delta.length()));
        result.put("targetSight", Boolean.toString(w.hasLineOfSight(target)));
        result.put("targetHp", number(target.getHealth()));
        result.put("targetImmune", Integer.toString(target.getNoDamageTicks()));
        if (target instanceof Mob mob) {
            result.put("targetAim", aim(c, mob));
            if (now - spearAt <= 1 && spearTarget == mob.getEntityId() && SpearSpace.active(mob)) {
                result.put("spearSpeed", number(speed));
                result.put("spearBonus", number(bonus));
                result.put("spearRoom", number(room));
            }
        }
        delta.setY(0);
        if (delta.lengthSquared() > .0001) {
            var velocity = w.getVelocity().clone().subtract(target.getVelocity());
            result.put("closingSpeed", number(velocity.dot(delta.normalize())));
        }
        return result;
    }

    /** A player's own wolves. Never include another player's identity, location or combat stats. */
    String detail(Companion c) {
        long now = c.app.time;
        Map<String, String> snapshot = sample(c);
        String mode = snapshot.get("combatState");
        String phase = switch (mode) {
            case "PAUSED" -> "일시 정지";
            case "TRANSFER" -> "이동 처리 중";
            case "SITTING" -> "앉음";
            case "HELD" -> "이동 제한";
            case "ESCAPE" -> "위험 회피";
            case "RETREAT" -> "후퇴";
            case "INTERCEPT" -> "크리퍼 저지";
            case "DODGE" -> "투사체 피하기";
            case "REFLEX" -> "회피 기동";
            case "DIVE" -> "잠수";
            case "RETURN" -> "복귀";
            case "KITE" -> "거리 벌리기";
            case "ASSIST" -> "동료 지원";
            case "RESTRICTED" -> "교전 제한";
            case "POST" -> "자리 지킴";
            case "COUNTER" -> "반격";
            case "URGENT" -> "긴급 호위";
            case "ENGAGE" -> "교전";
            case "GUARD" -> "호위 대기";
            case "FOLLOW" -> "따라가기";
            default -> "대기";
        };
        String route = snapshot.get("routeState");
        String path = switch (route) {
            case "AIR" -> "공중 이동";
            case "SEARCH" -> "경로 탐색";
            case "SHARED" -> "공유 경로";
            case "ROUTE" -> "우회 경로";
            case "PATH" -> "일반 경로";
            default -> "";
        };
        StringBuilder text = new StringBuilder(LocaleText.msg(phase, mode.toLowerCase(Locale.ROOT)));
        if (!path.isEmpty()) text.append(" · ").append(LocaleText.msg(path, route.toLowerCase(Locale.ROOT)));
        if (snapshot.containsKey("defenseMove"))
            text.append(" · ").append(LocaleText.msg(defense.ko, defense.name())).append(age(now - defenseAt));
        if (snapshot.containsKey("chargeAim")) {
            String who = switch (chargeAim) {
                case "SELF" -> "자신";
                case "PACK" -> "동료";
                case "OWNER" -> "주인";
                case "NONE" -> "없음";
                default -> "다른 개체";
            };
            text.append(LocaleText.msg(" · 돌진 표적 " + who, " · charge target " + chargeAim));
        }
        if (snapshot.containsKey("entryMove")) text.append(" · ").append(LocaleText.msg(move.ko, move.name())).append(age(now - moveAt));
        if (snapshot.containsKey("biteAction")) text.append(" · ").append(LocaleText.msg(bite.ko, bite.name())).append(age(now - biteAt));
        if (snapshot.containsKey("spearSpeed")) {
            text.append(LocaleText.msg(" · 창 상대속도 약 ", " · spear closing ~")).append(snapshot.get("spearSpeed"))
                .append(LocaleText.msg("칸/초 · 예상 추가 피해 ", " blocks/s · estimated bonus ")).append(snapshot.get("spearBonus"));
        }
        long wait = Math.max(0, c.nextAttack - now);
        text.append(LocaleText.msg(" · 물기 " + wait + "틱", " · bite in " + wait + "t"));
        if (c.wolf.getTarget() instanceof Mob target && snapshot.containsKey("targetGap")) {
            text.append(LocaleText.msg(" · 표적 거리 ", " · target gap ")).append(snapshot.get("targetGap"))
                .append(" / ").append(number(Tactics.meleeReach(c.wolf, target)));
            if ("false".equals(snapshot.get("targetSight"))) text.append(LocaleText.msg(" · 시야 막힘", " · blocked"));
        }
        return text.toString();
    }

    private static String age(long ticks) {
        return ticks <= 0 ? "" : LocaleText.msg(" (" + ticks + "틱 전)", " (" + ticks + "t ago)");
    }
}
