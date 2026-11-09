using System;
using System.IO;
using System.Text;

// Test receiver only. Windows java.exe decodes argv through the system ANSI code page,
// so it cannot certify the native driver's UTF-16 argument contract (JDK-8368853).
internal static class LiteralArgumentsCli
{
    private static string Encoded(string text)
    {
        return Convert.ToBase64String(Encoding.UTF8.GetBytes(text));
    }

    public static int Main(string[] args)
    {
        if (args[0] == "version")
        {
            Console.Write("{\"version\":\"2.6\",\"ok\":true,\"command\":\"version\",\"data\":{\"version\":\"1.2.0\",\"target\":\"x86_64\",\"os\":\"windows\"}}");
        }
        else
        {
            string[] arguments = new string[args.Length - 1];
            Array.Copy(args, 1, arguments, 0, arguments.Length);
            Console.Write("{\"version\":\"2.6\",\"ok\":true,\"command\":\"snapshot\",\"data\":{\"arguments\":\""
                + Encoded(String.Join("\0", arguments)) + "\",\"cwd\":\"" + Encoded(Directory.GetCurrentDirectory())
                + "\",\"state\":\"" + Encoded(Environment.GetEnvironmentVariable("AGENT_DESKTOP_HOME")) + "\"}}");
        }
        return 0;
    }
}
