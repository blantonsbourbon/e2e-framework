using System;
using System.Drawing;
using System.Windows.Forms;

namespace E2eDesktopFixture
{
    /// <summary>
    /// E2E desktop fixture application (ticket #11).
    ///
    /// A small, deterministic WinForms app whose ONLY purpose is to give
    /// desktop E2E cases a controllable, resettable UIA target — it is not
    /// Notepad/Calculator and does not depend on OS-version-specific control
    /// naming.
    ///
    /// UIA identity contract (mirrored by the fake driver model in
    /// desktop/src/test/resources/fake-desktop/e2edesktopfixture.json):
    ///   - UIA AutomationId == Control.Name (stable ids below, e.g. "SaveButton")
    ///   - UIA Name == Text / AccessibleName (e.g. "Save", "E2E Fixture")
    ///
    /// Reset semantics: the app always starts in the deterministic initial
    /// state below; the "Reset" button restores it at any time. Restarting
    /// the exe is equally deterministic — there is no persisted state.
    /// </summary>
    internal static class Program
    {
        [STAThread]
        private static void Main(string[] args)
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }
    }

    /// <summary>Main window: "E2E Fixture".</summary>
    internal sealed class MainForm : Form
    {
        internal readonly TextBox NameField = MkField("NameField", "Name");
        internal readonly Button SaveButton = MkButton("SaveButton", "Save");
        internal readonly Label ResultLabel = MkLabel("ResultLabel", "Result", "ready");
        internal readonly Button OpenSecondButton = MkButton("OpenSecondButton", "Open Second Window");
        internal readonly Button DetailsToggleButton = MkButton("DetailsToggleButton", "Show Details");
        internal readonly GroupBox DetailsPanel = MkPanel("DetailsPanel", "Details");
        internal readonly TextBox DetailField = MkField("DetailField", "Detail Note");
        internal readonly CheckBox AgreeCheck = MkCheck("AgreeCheck", "Agree");
        internal readonly ComboBox ChoiceCombo = MkCombo("ChoiceCombo", "Choice");
        internal readonly ListBox LogArea = MkList("LogArea", "Log");
        internal readonly Button RenameButton = MkButton("RenameButton", "Rename Save");
        internal readonly Button TwinA = MkButton("TwinA", "Twin Action");
        internal readonly Button TwinB = MkButton("TwinB", "Twin Action");
        internal readonly Button MainDuplicateButton = MkButton("MainDuplicateButton", "Duplicate Action");
        internal readonly Label MainMarker = MkLabel("MainMarker", "Marker", "main");
        internal readonly Button ResetButton = MkButton("ResetButton", "Reset");

        private SecondForm _second;

        internal MainForm()
        {
            Text = "E2E Fixture";
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(460, 560);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;

            var panel = new GroupBox { Text = "Main Panel", Dock = DockStyle.Top, Height = 520 };
            int y = 12;
            NameField.SetBounds(12, y, 220, 23); y += 32;
            SaveButton.SetBounds(12, y, 90, 28); y += 40;
            ResultLabel.SetBounds(12, y, 300, 23); y += 36;
            OpenSecondButton.SetBounds(12, y, 180, 28); y += 40;
            DetailsToggleButton.SetBounds(12, y, 120, 28); y += 40;

            DetailsPanel.SetBounds(12, y, 420, 90); y += 104;
            DetailsPanel.Visible = false; // hidden until toggled — dynamic tree
            DetailField.SetBounds(12, 24, 200, 23);
            DetailsPanel.Controls.Add(DetailField);

            AgreeCheck.SetBounds(12, y, 120, 24); y += 32;
            ChoiceCombo.SetBounds(12, y, 120, 24); y += 36;
            LogArea.SetBounds(12, y, 420, 80); y += 96;
            RenameButton.SetBounds(12, y, 120, 28); y += 36;
            TwinA.SetBounds(12, y, 120, 28); TwinB.SetBounds(140, y, 120, 28); y += 36;
            MainDuplicateButton.SetBounds(12, y, 160, 28); y += 40;
            MainMarker.SetBounds(190, y - 4, 200, 23); y += 36;
            ResetButton.SetBounds(12, y, 90, 28);

            foreach (Control c in new Control[] {
                    NameField, SaveButton, ResultLabel, OpenSecondButton,
                    DetailsToggleButton, DetailsPanel, AgreeCheck, ChoiceCombo,
                    LogArea, RenameButton, TwinA, TwinB, MainDuplicateButton,
                    MainMarker, ResetButton })
            {
                panel.Controls.Add(c);
            }
            Controls.Add(panel);

            SaveButton.Click += (s, e) =>
                ResultLabel.Text = "saved:" + NameField.Text;
            OpenSecondButton.Click += (s, e) => OpenSecond();
            DetailsToggleButton.Click += (s, e) =>
                DetailsPanel.Visible = !DetailsPanel.Visible;
            AgreeCheck.CheckedChanged += (s, e) => Log("agree=" + AgreeCheck.Checked);
            ChoiceCombo.SelectedIndexChanged += (s, e) =>
                Log("choice=" + ChoiceCombo.Text);
            RenameButton.Click += (s, e) => SaveButton.Text = "Save Renamed";
            TwinA.Click += (s, e) => MainMarker.Text = "twin-a";
            TwinB.Click += (s, e) => MainMarker.Text = "twin-b";
            MainDuplicateButton.Click += (s, e) => MainMarker.Text = "main-duplicate";
            ResetButton.Click += (s, e) => Reset();
            FormClosed += (s, e) => { if (_second != null && !_second.IsDisposed) _second.Close(); };
        }

        private void OpenSecond()
        {
            if (_second == null || _second.IsDisposed)
            {
                _second = new SecondForm();
            }
            _second.Show();
            _second.Activate();
        }

        private void Log(string line)
        {
            LogArea.Items.Add(line);
            LogArea.TopIndex = LogArea.Items.Count - 1;
        }

        /// <summary>Deterministic initial state — also the reset target.</summary>
        internal void Reset()
        {
            NameField.Text = "";
            ResultLabel.Text = "ready";
            DetailsPanel.Visible = false;
            DetailField.Text = "";
            AgreeCheck.Checked = false;
            ChoiceCombo.SelectedIndex = 0;
            LogArea.Items.Clear();
            SaveButton.Text = "Save";
            MainMarker.Text = "main";
            if (_second != null && !_second.IsDisposed)
            {
                _second.Reset();
            }
        }

        // ---------- control factories (stable AutomationId == Name) ----------

        private static TextBox MkField(string id, string accessibleName)
        {
            return new TextBox { Name = id, AccessibleName = accessibleName };
        }

        private static Button MkButton(string id, string text)
        {
            return new Button { Name = id, Text = text };
        }

        private static Label MkLabel(string id, string accessibleName, string text)
        {
            return new Label
            {
                Name = id,
                AccessibleName = accessibleName,
                Text = text,
                AutoSize = true
            };
        }

        private static GroupBox MkPanel(string id, string text)
        {
            return new GroupBox { Name = id, Text = text, AccessibleName = text };
        }

        private static CheckBox MkCheck(string id, string text)
        {
            return new CheckBox { Name = id, Text = text };
        }

        private static ComboBox MkCombo(string id, string accessibleName)
        {
            var c = new ComboBox
            {
                Name = id,
                AccessibleName = accessibleName,
                DropDownStyle = ComboBoxStyle.DropDownList
            };
            c.Items.AddRange(new object[] { "A", "B" });
            c.SelectedIndex = 0;
            return c;
        }

        private static ListBox MkList(string id, string accessibleName)
        {
            return new ListBox { Name = id, AccessibleName = accessibleName };
        }
    }

    /// <summary>Second window: "E2E Fixture — Second".</summary>
    internal sealed class SecondForm : Form
    {
        internal readonly TextBox SecondField = MkField("SecondField", "Second Name");
        internal readonly Button SecondSaveButton = MkButton("SecondSaveButton", "Save Second");
        internal readonly Label SecondResult = MkLabel("SecondResult", "Second Result", "ready");
        internal readonly Button SecondDuplicateButton = MkButton("SecondDuplicateButton", "Duplicate Action");
        internal readonly Label SecondMarker = MkLabel("SecondMarker", "Marker", "second");
        internal readonly Button CloseSecondButton = MkButton("CloseSecondButton", "Close");

        internal SecondForm()
        {
            Text = "E2E Fixture — Second";
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(360, 240);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;

            var panel = new GroupBox { Text = "Second Panel", Dock = DockStyle.Fill, Padding = new Padding(8) };
            SecondField.SetBounds(12, 30, 200, 23);
            SecondSaveButton.SetBounds(12, 66, 110, 28);
            SecondResult.SetBounds(12, 104, 300, 23);
            SecondDuplicateButton.SetBounds(12, 140, 160, 28);
            SecondMarker.SetBounds(190, 144, 150, 23);
            CloseSecondButton.SetBounds(220, 176, 90, 28);
            panel.Controls.Add(SecondField);
            panel.Controls.Add(SecondSaveButton);
            panel.Controls.Add(SecondResult);
            panel.Controls.Add(SecondDuplicateButton);
            panel.Controls.Add(SecondMarker);
            panel.Controls.Add(CloseSecondButton);
            Controls.Add(panel);

            SecondSaveButton.Click += (s, e) =>
                SecondResult.Text = "second-saved:" + SecondField.Text;
            SecondDuplicateButton.Click += (s, e) => SecondMarker.Text = "second-duplicate";
            CloseSecondButton.Click += (s, e) => Close();
        }

        internal void Reset()
        {
            SecondField.Text = "";
            SecondResult.Text = "ready";
            SecondMarker.Text = "second";
        }

        private static TextBox MkField(string id, string accessibleName)
        {
            return new TextBox { Name = id, AccessibleName = accessibleName };
        }

        private static Button MkButton(string id, string text)
        {
            return new Button { Name = id, Text = text };
        }

        private static Label MkLabel(string id, string accessibleName, string text)
        {
            return new Label
            {
                Name = id,
                AccessibleName = accessibleName,
                Text = text,
                AutoSize = true
            };
        }
    }
}
