import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "Patient AI Summaries & Trace Timeline",
  description: "Local llama3.2:3b clinical note summarization with metadata-only trace timeline",
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="en">
      <body className="min-h-screen antialiased">{children}</body>
    </html>
  );
}
