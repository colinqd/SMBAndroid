package org.smbclient.app.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 应用解锁密码哈希的单测（不依赖 Android）。 */
public class PasswordHasherTest {

    private static final int FAST_ITERATIONS = 1000;

    @Test
    public void saltIsHexAndRandom() {
        String a = PasswordHasher.newSalt();
        String b = PasswordHasher.newSalt();
        assertEquals(32, a.length());
        assertTrue(a.matches("[0-9a-f]+"));
        assertNotEquals(a, b);
    }

    @Test
    public void hashIsDeterministicForSameSalt() {
        String salt = PasswordHasher.newSalt();
        assertEquals(PasswordHasher.hash("secret", salt, FAST_ITERATIONS),
                PasswordHasher.hash("secret", salt, FAST_ITERATIONS));
    }

    @Test
    public void differentSaltProducesDifferentHash() {
        String h1 = PasswordHasher.hash("secret", PasswordHasher.newSalt(), FAST_ITERATIONS);
        String h2 = PasswordHasher.hash("secret", PasswordHasher.newSalt(), FAST_ITERATIONS);
        assertNotEquals(h1, h2);
    }

    @Test
    public void verifyAcceptsCorrectPassword() {
        String salt = PasswordHasher.newSalt();
        String hash = PasswordHasher.hash("p@ssw0rd", salt, FAST_ITERATIONS);
        assertTrue(PasswordHasher.verify("p@ssw0rd", salt, FAST_ITERATIONS, hash));
    }

    @Test
    public void verifyRejectsWrongPassword() {
        String salt = PasswordHasher.newSalt();
        String hash = PasswordHasher.hash("p@ssw0rd", salt, FAST_ITERATIONS);
        assertFalse(PasswordHasher.verify("p@ssw0rD", salt, FAST_ITERATIONS, hash));
    }

    @Test
    public void verifyRejectsMissingStoredData() {
        assertFalse(PasswordHasher.verify("x", "", FAST_ITERATIONS, ""));
        assertFalse(PasswordHasher.verify("x", null, FAST_ITERATIONS, null));
        assertFalse(PasswordHasher.verify(null, "abcd", FAST_ITERATIONS, "abcd"));
    }

    @Test
    public void defaultIterationsMatchStoredConstant() {
        String salt = PasswordHasher.newSalt();
        assertEquals(PasswordHasher.hash("abc123", salt, PasswordHasher.DEFAULT_ITERATIONS),
                PasswordHasher.hash("abc123", salt));
        assertTrue(PasswordHasher.verify("abc123", salt, PasswordHasher.DEFAULT_ITERATIONS,
                PasswordHasher.hash("abc123", salt)));
    }

    @Test
    public void usernameValidation() {
        assertNull(PasswordHasher.validateUsername("admin"));
        assertNull(PasswordHasher.validateUsername("张三"));
        assertTrue(PasswordHasher.validateUsername("").contains("不能为空"));
        assertTrue(PasswordHasher.validateUsername(null).contains("不能为空"));
        assertTrue(PasswordHasher.validateUsername("   ").contains("不能为空"));
        assertTrue(PasswordHasher.validateUsername("a b").contains("空格"));
        assertTrue(PasswordHasher.validateUsername(repeat('a', 33)).contains("32"));
    }

    @Test
    public void passwordValidation() {
        assertNull(PasswordHasher.validatePassword("abcd"));
        assertTrue(PasswordHasher.validatePassword("").contains("不能为空"));
        assertTrue(PasswordHasher.validatePassword("abc").contains("至少 4"));
        assertTrue(PasswordHasher.validatePassword(repeat('a', 129)).contains("128"));
    }

    @Test
    public void confirmationValidation() {
        assertNull(PasswordHasher.validateConfirmation("abcd", "abcd"));
        assertTrue(PasswordHasher.validateConfirmation("abcd", "abce").contains("不一致"));
        assertTrue(PasswordHasher.validateConfirmation("abcd", null).contains("不一致"));
    }

    @Test
    public void constantTimeEqualsBehavesLikeEquals() {
        assertTrue(PasswordHasher.constantTimeEquals("abc", "abc"));
        assertFalse(PasswordHasher.constantTimeEquals("abc", "abd"));
        assertFalse(PasswordHasher.constantTimeEquals("abc", "ab"));
        assertFalse(PasswordHasher.constantTimeEquals(null, "ab"));
    }

    private static String repeat(char c, int times) {
        StringBuilder sb = new StringBuilder(times);
        for (int i = 0; i < times; i++) {
            sb.append(c);
        }
        return sb.toString();
    }
}
